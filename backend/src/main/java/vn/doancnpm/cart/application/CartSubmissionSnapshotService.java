package vn.doancnpm.cart.application;

import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.cart.domain.*;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.identity.application.IdentityWriteFence;
import static vn.doancnpm.catalog.domain.CatalogTypes.ProductType.MADE_TO_ORDER_DRINK;

/**
 * Internal P01 cart/price capture, not admission, an order, a reservation or payment.
 * The caller must persist any resulting intent in this SAME transaction. The value
 * is not a reusable eligibility token. User -> Catalog -> Cart locks last to commit.
 */
@Service
public class CartSubmissionSnapshotService {
    public record Line(UUID cartLineId,int quantity,CartSelection selection,
                       CatalogSelectionService.PriceSnapshot pricing) {}
    public record Snapshot(UUID customerId,UUID cartId,long cartVersion,Instant capturedAt,
                           List<Line> lines,String totalVnd) {
        public Snapshot { lines=List.copyOf(lines); }
        @Override public String toString() { return "CartSubmissionSnapshot[redacted]"; }
    }
    private final CartStore store;
    private final CartReadService reads;
    private final CatalogSelectionService catalog;
    private final CatalogConsistencyGuard guard;
    private final IdentityWriteFence identity;
    public CartSubmissionSnapshotService(CartStore store,CartReadService reads,
            CatalogSelectionService catalog,CatalogConsistencyGuard guard,IdentityWriteFence identity) {
        this.store=store;this.reads=reads;this.catalog=catalog;this.guard=guard;this.identity=identity;
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public Snapshot capture(CartSession.Owner owner,UUID expectedCart,String expectedVersion) {
        if(owner==null||owner.user()==null) throw new AccessDeniedException("Authenticated customer required");
        identity.lock(owner.authentication(),Set.of());
        identity.requirePermission(owner.authentication(),"CHECKOUT_OWN_CREATE");
        return captureCart(owner.user(),owner,expectedCart,expectedVersion,false);
    }

    /** For an already scoped staff inquiry. Customer session and pending-merge checks are repeated on consent. */
    @Transactional(propagation=Propagation.MANDATORY)
    public Snapshot captureForInquiryReview(org.springframework.security.core.Authentication staff,UUID customer,UUID cart,String version,boolean detached) {
        identity.lock(staff,Set.of(customer));
        identity.requireNormalPermission(staff,"ORDER_STORE_READ");
        return captureCart(customer,null,cart,version,detached);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public Snapshot captureForConsent(CartSession.Owner owner,UUID cart,String version,boolean detached) {
        if (!detached) return capture(owner,cart,version);
        if (owner==null || owner.user()==null) throw new AccessDeniedException("Authenticated customer required");
        identity.lock(owner.authentication(),Set.of());
        identity.requirePermission(owner.authentication(),"CHECKOUT_OWN_CREATE");
        return captureCart(owner.user(),null,cart,version,true);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void close(Snapshot snapshot) {
        int updated=store.jdbc().update("""
            UPDATE carts SET state='SUBMITTED',version=version+1,updated_at=clock_timestamp()
            WHERE id=? AND user_id=? AND version=? AND state='ACTIVE'
            """,snapshot.cartId(),snapshot.customerId(),snapshot.cartVersion());
        if(updated!=1)throw CartProblem.conflict("CART_STALE");
    }

    private Snapshot captureCart(UUID customer,CartSession.Owner owner,UUID expectedCart,String expectedVersion,boolean detached) {
        long version=CartSelection.version(expectedVersion);
        if(expectedCart==null) throw CartProblem.invalid();
        store.jdbc().execute((ConnectionCallback<Void>) connection->{
            if(connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                throw new IllegalStateException("Cart submission capture requires READ_COMMITTED");
            return null;
        });
        guard.shared();
        var own=detached?store.get(expectedCart,false):store.find(customer,null);
        // Do not acquire a foreign cart lock or disclose its existence.
        if(own==null||!customer.equals(own.userId())||!own.id().equals(expectedCart)) throw new CartProblem(404,"NOT_FOUND");
        var root=store.get(own.id(),true);
        if(root==null||!customer.equals(root.userId())||!(detached?"SUBMITTED":"ACTIVE").equals(root.state())||root.version()!=(detached?Math.addExact(version,1):version))
            throw CartProblem.conflict("CART_STALE");
        Instant now=store.jdbc().queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();
        if(!detached&&!root.expiresAt().isAfter(now)) throw CartProblem.conflict("CART_EXPIRED");
        if(owner!=null&&reads.pending(owner)) throw CartProblem.conflict("CART_MERGE_REQUIRED");
        var items=store.items(root.id());
        if(items.isEmpty()||items.size()>20||items.stream().mapToInt(CartStore.Item::quantity).sum()>50) throw CartProblem.conflict("LIMIT_EXCEEDED");
        var lines=new ArrayList<Line>();long total=0;
        for(var item:items){
            if(item.quantity()<1||item.quantity()>10)throw CartProblem.conflict("LIMIT_EXCEEDED");
            var selection=CartSelection.of(item.variantId(),item.selection().choices(),item.selection().texts());
            var price=catalog.deliverySnapshot(selection.variantId(),selection.choices(),selection.texts());
            if(price.type()!=MADE_TO_ORDER_DRINK)throw CartProblem.conflict("P01_CART_REQUIRED");
            if(!store.json(price).equals(store.json(item.saved())))throw CartProblem.conflict("CATALOG_CHANGED");
            total=vn.doancnpm.catalog.domain.Money.add(total,vn.doancnpm.catalog.domain.Money.multiply(vn.doancnpm.catalog.domain.Money.parse(price.unitPriceVnd()),item.quantity()));
            lines.add(new Line(item.id(),item.quantity(),selection,price));
        }
        now=store.jdbc().queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();
        if(!detached&&!root.expiresAt().isAfter(now)) throw CartProblem.conflict("CART_EXPIRED");
        return new Snapshot(customer,root.id(),version,now,
            lines,vn.doancnpm.catalog.domain.Money.format(total));
    }
}
