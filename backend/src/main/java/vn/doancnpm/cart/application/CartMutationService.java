package vn.doancnpm.cart.application;

import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.doancnpm.cart.domain.*;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.catalog.domain.Money;
import static vn.doancnpm.cart.application.CartViews.*;
import vn.doancnpm.common.audit.BusinessAudit;

/** One transaction owns a request receipt, all involved cart roots and its business audit. */
@Service
public class CartMutationService {
    private final vn.doancnpm.identity.application.IdentityWriteFence identity;
    private final CartStore store;
    private final CartReadService reads;
    private final CatalogSelectionService catalog;
    private final CatalogConsistencyGuard guard;
    private final TransactionTemplate tx;
    private final BusinessAudit audit;
    public CartMutationService(CartStore store,CartReadService reads,CatalogSelectionService catalog,CatalogConsistencyGuard guard,PlatformTransactionManager manager,BusinessAudit audit,vn.doancnpm.identity.application.IdentityWriteFence identity) {
        this.identity=identity;this.store=store;this.reads=reads;this.catalog=catalog;this.guard=guard;this.tx=new TransactionTemplate(manager);this.audit=audit;
    }
    public View mutate(CartSession.Owner owner,String key,String operation,UUID lineId,CartSelection selection,int quantity,String expectedVersion) {
        return mutate(owner,key,operation,lineId,selection,quantity,expectedVersion,null);
    }
    public View mutate(CartSession.Owner owner,String key,String operation,UUID lineId,CartSelection selection,int quantity,String expectedVersion,String expectedUnitPriceVnd) {
        return mutate(owner,key,operation,lineId,selection,quantity,expectedVersion,expectedUnitPriceVnd,null);
    }
    public View mutate(CartSession.Owner owner,String key,String operation,UUID lineId,CartSelection selection,int quantity,
                       String expectedVersion,String expectedUnitPriceVnd,UUID expectedCartId) {
        if(expectedUnitPriceVnd!=null){
            if(!operation.equals("POST")&&!operation.equals("PATCH"))throw CartProblem.invalid();
            try{Money.parse(expectedUnitPriceVnd);}catch(IllegalArgumentException invalid){throw CartProblem.invalid();}
        }
        if(key==null||!key.matches("[!-~]{1,128}")) throw CartProblem.invalid();
        long version=CartSelection.version(expectedVersion);
        if(!operation.equals("DELETE")&&!operation.equals("MERGE")&&(quantity<1||quantity>10)) throw CartProblem.invalid();
        String requestHash=CartSelection.hash(store.json(expectedCartId!=null?Arrays.asList(3,operation,lineId,selection,quantity,expectedVersion,expectedUnitPriceVnd,expectedCartId):expectedUnitPriceVnd==null
            ?Arrays.asList(1,operation,lineId,selection,quantity,expectedVersion)
            :Arrays.asList(2,operation,lineId,selection,quantity,expectedVersion,expectedUnitPriceVnd)));
        String keyHash=CartSelection.hash(key);
        // Immutable replay does not require a product to still be on sale, nor a now-current cart version.

        for(int attempt=0;attempt<3;attempt++) {
            try { return tx.execute(status->execute(owner,keyHash,requestHash,operation,lineId,selection,quantity,version,expectedUnitPriceVnd,expectedCartId)); }
            catch(RuntimeException failure) {
                // PostgreSQL55P03 is not always translated to PessimisticLockingFailureException.
                if(hasState(failure,"55P03")) throw new CartProblem(503,"CART_RETRY_REQUIRED");
                if(!retryable(failure)) throw failure;
                if(attempt==2) throw new CartProblem(503,"CART_RETRY_REQUIRED");
            }
        }
        throw new IllegalStateException("Unreachable retry bound");
    }
    public void reorder(CartSession.Owner owner,UUID journeyId,String key,String expectedVersion,
                        List<CartSubmissionSnapshotService.Line> lines) {
        if(owner.user()==null||key==null||!key.matches("[!-~]{1,128}")||lines.isEmpty()||lines.size()>20)
            throw CartProblem.invalid();
        long expected=CartSelection.version(expectedVersion);
        String keyHash=CartSelection.hash(key);
        String hash=CartSelection.hash(store.json(List.of("V56_REORDER",journeyId,expected)));
        tx.executeWithoutResult(status->{
            identity.lock(owner.authentication(),Set.of());
            identity.requirePermission(owner.authentication(),"CHECKOUT_OWN_CREATE");
            if(receipt(owner,keyHash,hash,false)!=null)return;
            guard.shared();
            if(reads.pending(owner))throw CartProblem.conflict("CART_MERGE_REQUIRED");
            var target=store.find(owner.user(),null);
            if(target==null)target=create(owner);
            target=store.get(target.id(),true);
            if(!"ACTIVE".equals(target.state())||target.version()!=expected)throw CartProblem.conflict("CART_STALE");
            if(Boolean.FALSE.equals(store.jdbc().queryForObject("SELECT expires_at>clock_timestamp() FROM carts WHERE id=?",
                    Boolean.class,target.id())))throw CartProblem.conflict("CART_EXPIRED");
            for(var line:lines)edit(target,"POST",null,line.selection(),line.quantity(),line.pricing().unitPriceVnd());
            enforceLimits(target.id());
            store.touch(target);
            audit(owner,target.id(),"CART_REORDERED");
            store.jdbc().update("""
                INSERT INTO cart_mutations(id,owner_scope,key_hash,request_hash,response_json)
                VALUES (?,?,?,?,?::jsonb)
                """,UUID.randomUUID(),owner.scope(),keyHash,hash,store.json(reads.current(owner)));
        });
    }

    private View execute(CartSession.Owner owner,String key,String hash,String op,UUID lineId,CartSelection selection,int quantity,long expected,String expectedUnitPriceVnd,UUID expectedCartId) {
        JdbcTemplate jdbc=store.jdbc();
        jdbc.execute("SET LOCAL lock_timeout='5s'");
        if(owner.user()!=null) {
            identity.lock(owner.authentication(),Set.of());
            identity.requirePermission(owner.authentication(),"CHECKOUT_OWN_CREATE");
        }
        View original=receipt(owner,key,hash,false);
        if(original!=null) return original;
        guard.shared();
        jdbc.update("INSERT INTO cart_mutations(id,owner_scope,key_hash,request_hash) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",UUID.randomUUID(),owner.scope(),key,hash);
        View replay=receipt(owner,key,hash,true);
        if(replay!=null) return replay;
        var target=store.find(owner.user(),owner.binding());
        if(expectedCartId!=null&&(target==null||!expectedCartId.equals(target.id())))throw CartProblem.conflict("CART_STALE");
        if(target==null) target=create(owner);
        UUID targetId=target.id();
        var source=reads.pending(owner)?store.get(owner.pending().source(),false):null;
        var ids=new ArrayList<UUID>();ids.add(targetId);
        if(source!=null&&!source.id().equals(targetId)) ids.add(source.id());
        ids.sort(Comparator.comparing(UUID::toString));
        for(UUID id:ids) store.get(id,true);
        if(jdbc.queryForObject("SELECT count(*) FROM cart_mutations WHERE owner_scope=?",Long.class,owner.scope())>10000
            ||jdbc.queryForObject("SELECT count(*) FROM cart_mutations WHERE owner_scope=? AND created_at>clock_timestamp()-INTERVAL '1 minute'",Long.class,owner.scope())>120)
            throw new CartProblem(429,"CART_RATE_LIMITED");
        target=store.get(targetId,false);
        if(source!=null) source=store.get(source.id(),false);
        if(!target.state().equals("ACTIVE")) throw CartProblem.conflict("CART_STALE");
        Instant now=jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();
        if(target.userId()!=null&&!target.expiresAt().isAfter(now)) {
            store.jdbc().update("UPDATE carts SET state='EXPIRED',version=version+1 WHERE id=?",target.id());
            audit(owner,target.id(),"CART_EXPIRED");
            if(expectedCartId!=null)throw CartProblem.conflict("CART_STALE");
            target=create(owner);targetId=target.id();
        }
        var active=target;
        if(!op.equals("MERGE")&&lineId!=null&&store.items(targetId).stream().noneMatch(i->i.id().equals(lineId))) {
            if(source==null||!source.state().equals("ACTIVE")||store.items(source.id()).stream().noneMatch(i->i.id().equals(lineId)))
                throw new CartProblem(404,"NOT_FOUND");
            active=source; // Only this session's server-claimed guest intent may be repaired/deleted.
        }
        if(op.equals("MERGE")) {
            if(owner.user()==null) throw new CartProblem(401,"AUTHENTICATION_REQUIRED");
            if(target.version()!=expected) throw CartProblem.conflict("CART_STALE");
            // A consumed source is a durable no-op even with a NEW idempotency key.
            if(source!=null) merge(owner,source,target);
        } else {
            if(active.version()!=expected) throw CartProblem.conflict("CART_STALE");
            edit(active,op,lineId,selection,quantity,expectedUnitPriceVnd);
            enforceLimits(active.id());
            store.touch(active);
            audit(owner,active.id(),"CART_"+op);
        }
        View result=reads.current(owner);
        jdbc.update("UPDATE cart_mutations SET response_json=?::jsonb WHERE owner_scope=? AND key_hash=?",store.json(result),owner.scope(),key);
        return result;
    }
    private void edit(CartStore.Root root,String op,UUID lineId,CartSelection selection,int quantity) {
        edit(root,op,lineId,selection,quantity,null);
    }
    private void edit(CartStore.Root root,String op,UUID lineId,CartSelection selection,int quantity,String expectedUnitPriceVnd) {
        var items=store.items(root.id());
        var existing=lineId==null?null:items.stream().filter(i->i.id().equals(lineId)).findFirst().orElseThrow(()->new CartProblem(404,"NOT_FOUND"));
        if(op.equals("DELETE")) {store.jdbc().update("DELETE FROM cart_items WHERE id=? AND cart_id=?",lineId,root.id());return;}
        if(existing!=null) selection=CartSelection.of(existing.variantId(),selection.choices(),selection.texts());
        var price=catalog.deliverySnapshot(selection.variantId(),selection.choices(),selection.texts());
        if(expectedUnitPriceVnd!=null&&!expectedUnitPriceVnd.equals(price.unitPriceVnd()))
            throw CartProblem.conflict("CART_PREVIEW_PRICE_CHANGED");
        if(existing!=null&&!existing.variantId().equals(selection.variantId())) throw CartProblem.invalid();
        CartSelection normalized=selection;
        var same=items.stream().filter(i->i.fingerprint().equals(normalized.fingerprint())&&(lineId==null||!i.id().equals(lineId))).findFirst().orElse(null);
        UUID id=existing==null?UUID.randomUUID():existing.id();
        if(same!=null) {
            if(!same.selection().encoded().equals(selection.encoded())) throw CartProblem.conflict("SELECTION_HASH_CONFLICT");
            if(op.equals("PATCH")) throw CartProblem.conflict("CONFIGURATION_CONFLICT");
            quantity=Math.addExact(same.quantity(),quantity);id=same.id();
        }
        if(quantity>10) throw CartProblem.conflict("LIMIT_EXCEEDED");
        Money.multiply(Money.parse(price.unitPriceVnd()),quantity);
        store.save(root.id(),id,selection,quantity,price);
    }
    private void enforceLimits(UUID id) {
        var items=store.items(id);
        if(items.size()>20||items.stream().mapToInt(CartStore.Item::quantity).sum()>50) throw CartProblem.conflict("LIMIT_EXCEEDED");
        long total=0;
        for(var item:items) total=Money.add(total,Money.multiply(Money.parse(item.saved().unitPriceVnd()),item.quantity()));
    }
    private void merge(CartSession.Owner owner,CartStore.Root source,CartStore.Root target) {
        if(!source.state().equals("ACTIVE")) throw CartProblem.conflict("MERGE_CONFLICT");
        var all=new ArrayList<CartStore.Item>();all.addAll(store.items(target.id()));all.addAll(store.items(source.id()));
        for(var item:all) {
            var s=item.selection();
            try {
                var fresh=catalog.deliverySnapshot(s.variantId(),s.choices(),s.texts());
                if(!store.json(fresh).equals(store.json(item.saved()))) throw CartProblem.conflict("MERGE_CONFLICT");
            } catch(CatalogProblem failure) { throw CartProblem.conflict("MERGE_CONFLICT"); }
        }
        for(var item:store.items(source.id())) edit(target,"POST",null,item.selection(),item.quantity());
        enforceLimits(target.id());
        store.touch(target);
        store.jdbc().update("UPDATE carts SET state='MERGED',version=version+1,updated_at=clock_timestamp() WHERE id=?",source.id());
        int consumed=store.jdbc().update("UPDATE cart_merge_intents SET target_cart_id=?,consumed_at=clock_timestamp() WHERE source_cart_id=? AND user_id=? AND consumed_at IS NULL",target.id(),source.id(),owner.user());
        if(consumed!=1) throw CartProblem.conflict("MERGE_CONFLICT");
        audit(owner,target.id(),"CART_MERGED");
    }
    private View receipt(CartSession.Owner owner,String key,String hash,boolean lock) {
        return store.jdbc().query("SELECT request_hash,response_json FROM cart_mutations WHERE owner_scope=? AND key_hash=?"+(lock?" FOR UPDATE":""),(rs,n)->{
            if(!hash.equals(rs.getString(1))) throw CartProblem.conflict("IDEMPOTENCY_CONFLICT");
            String body=rs.getString(2);return body==null?null:store.decode(body,View.class);
        },owner.scope(),key).stream().filter(Objects::nonNull).findFirst().orElse(null);
    }
    private void audit(CartSession.Owner owner,UUID id,String action) {
        audit.record(owner.user()==null?BusinessAudit.Actor.anonymous():BusinessAudit.Actor.user(owner.user()),action,"CART",id,"Customer cart mutation");
    }
    private CartStore.Root create(CartSession.Owner owner) {
        var creation=store.create(owner.user(),owner.binding());
        if(creation.created()) audit(owner,creation.root().id(),"CART_CREATED");
        return creation.root();
    }
    static boolean retryable(Throwable failure) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause()) if(cause instanceof SQLException sql&&Set.of("40P01","40001").contains(sql.getSQLState())) return true;
        return false;
    }
    private static boolean hasState(Throwable failure,String state) {
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())
            if(cause instanceof SQLException sql&&state.equals(sql.getSQLState())) return true;
        return false;
    }
}
