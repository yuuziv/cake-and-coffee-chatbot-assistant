package vn.doancnpm.checkout.application;

import static vn.doancnpm.capacity.domain.PlannerModel.*;
import static vn.doancnpm.checkout.domain.CheckoutModel.*;
import static vn.doancnpm.checkout.domain.CheckoutProblem.Code.*;
import static vn.doancnpm.checkout.infrastructure.CheckoutStore.*;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

import vn.doancnpm.capacity.domain.*;
import vn.doancnpm.checkout.domain.*;
import vn.doancnpm.checkout.infrastructure.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/**
 * Internal scoped admission, expiry and own-unpaid cancellation writers. Opt-in transports and
 * operational policy/authority remain separate; no real payment, consumption or impersonation.
 */
@Service
public class CheckoutCore {
    private final CheckoutStore store;
    private final CheckoutSnapshot snapshots;
    private final CheckoutLocks locks;
    private final CheckoutOccupancy occupancy;
    private final CheckoutPolicy policy;
    private final IdentityWriteFence identities;
    private final BusinessAudit audit;
    private final TransactionTemplate read, write;

    private record Publish(long expected, Bundle bundle) {}

    private record Revoke(long expected) {}

    private record AdmissionDiscovery(Issued original, CheckoutSnapshot.Frame prepared) {}

    public CheckoutCore(
            CheckoutStore store,
            CheckoutSnapshot snapshots,
            CheckoutLocks locks,
            CheckoutOccupancy occupancy,
            CheckoutPolicy policy,
            IdentityWriteFence identities,
            BusinessAudit audit,
            PlatformTransactionManager manager) {
        this.store = store;
        this.snapshots = snapshots;
        this.locks = locks;
        this.occupancy = occupancy;
        this.policy = policy;
        this.identities = identities;
        this.audit = audit;
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setTimeout(15);
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        write.setTimeout(15);
    }

    /** Fail-start capability for the separately packaged, scoped C2 admission boundary. */
    public static String c2BoundaryProtocol() {
        return "C2_SCOPED_ADMISSION_V1";
    }

    public boolean operationallyActivated() {
        return false;
    }

    private void outermost() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Checkout requires outermost transaction");
    }

    private UUID auth(Authentication auth, CheckoutPolicy.Settings s, String cap, boolean lock) {
        identities.requireCurrent(auth);
        UUID actor = identities.actor(auth);
        store.scope(s);
        store.grant(actor, s, cap, lock);
        return actor;
    }

    private <T> T run(Supplier<T> call) {
        try {
            return call.get();
        } catch (CheckoutLocks.CurrentnessChanged e) {
            throw new CheckoutProblem(REVISION_CONFLICT);
        } catch (AccessDeniedException e) {
            throw new CheckoutProblem(FORBIDDEN);
        } catch (vn.doancnpm.catalog.application.CatalogProblem
                | vn.doancnpm.cart.domain.CartProblem e) {
            throw new CheckoutProblem(CONSENT_REQUIRED);
        } catch (vn.doancnpm.inventory.domain.InventoryProblem
                | vn.doancnpm.resources.domain.ResourceProblem
                | PlannerProblem e) {
            throw new CheckoutProblem(DATA_UNAVAILABLE);
        } catch (org.springframework.dao.DataAccessException | TransactionException e) {
            String state = state(e);
            throw new CheckoutProblem(
                    Set.of("23505", "23503", "23514").contains(state)
                            ? REVISION_CONFLICT
                            : RETRY_REQUIRED);
        } catch (ArithmeticException | IllegalArgumentException e) {
            throw CheckoutProblem.invalid();
        }
    }

    private <T> T retry(Supplier<T> call) {
        for (int n = 0; ; n++) {
            try {
                return call.get();
            } catch (RuntimeException e) {
                if (Set.of("40P01", "40001").contains(state(e)) && n < 2) continue;
                throw e;
            }
        }
    }

    private static String state(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause())
            if (c instanceof java.sql.SQLException s) return s.getSQLState();
        return "";
    }

    private void guards(Authentication actor, CheckoutPolicy.Settings s, Set<UUID> people) {
        locks.users(actor, people);
        locks.guards(s.inventoryScope(), s.resourceScope(), people);
    }

    public Preview prepareDelivery(Authentication auth,Request request,UUID quote) {if(quote==null)throw CheckoutProblem.invalid();return prepareInternal(auth,request,quote,false);}
    public Preview prepare(Authentication auth, Request request) {return prepareInternal(auth,request,null,false);}
    public Preview prepareScheduled(Authentication auth,Request request){return prepareInternal(auth,request,null,true);}
    private Preview prepareInternal(Authentication auth,Request request,UUID deliveryQuote,boolean scheduledOnly) {
        outermost();
        if (request == null) throw CheckoutProblem.invalid();
        return run(
                () -> {
                    var s = policy.require();
                    return read.execute(
                            t -> {
                                auth(auth, s, "ADMIT", false);
                                var f = DemoDeliveryAdmission.capture(store,policy,auth,request,s,deliveryQuote,false,snapshots.capture(auth, request, s, false));
                                if(scheduledOnly)ScheduledCakeContract.requireCake(f);
                                return new Preview(
                                        f.bundle().versionId(),
                                        Long.toString(f.total()),
                                        f.consent(),
                                        f.changed(),
                                        f.at(),
                                        false);
                            });
                });
    }

    public Publication publish(Authentication auth,String key,long expected,Bundle bundle){return publishInternal(auth,key,expected,bundle,false);}
    public Publication publishScheduled(Authentication auth,String key,long expected,Bundle bundle){return publishInternal(auth,key,expected,bundle,true);}
    private Publication publishInternal(Authentication auth, String key, long expected, Bundle bundle,boolean scheduled) {
        outermost();
        CheckoutModel.key(key);
        if (expected < 0 || bundle == null) throw CheckoutProblem.invalid();
        return run(
                () -> {
                    var s = policy.require();
                    String body = store.json(scheduled?List.of("DEMO_P03_1",new Publish(expected,bundle)):new Publish(expected,bundle));
                    var replay =
                            read.execute(
                                    t -> {
                                        UUID a = auth(auth, s, "PLAN_PUBLISH", false);
                                        return store.replay(
                                                s.scope(),
                                                a.toString(),
                                                "PLAN_PUBLISHED",
                                                key,
                                                body,
                                                Publication.class);
                                    });
                    if (replay.isPresent()) return replay.get();
                    if(scheduled){ScheduledCakeContract.validateOperationalPlans(bundle);read.execute(tx->{identities.requirePermission(auth,"CATALOG_MANAGE");ScheduledCakeContract.scope(store,s,false);return null;});}
                    if (bundle.policy().handoff().stream()
                            .noneMatch(
                                    n ->
                                            n.kind() == ResourceKind.HANDOFF
                                                    && n.fromOffset() == 0
                                                    && n.untilOffset() == 1800))
                        throw CheckoutProblem.invalid();
                    if (!bundle.scopeId().equals(s.resourceScope())
                            || bundle.plans().isEmpty()
                            || bundle.plans().stream()
                                    .anyMatch(
                                            p ->
                                                    (p.kind() == ProductKind.SCHEDULED_CUSTOM_CAKE && !scheduled)
                                                            || p.kind()
                                                                            == ProductKind
                                                                                    .MADE_TO_ORDER_DRINK
                                                                    && p.freshnessSeconds() == null)
                            || bundle.policy().p03() != null
                            || scheduled && bundle.plans().stream().noneMatch(p->p.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE))
                        throw new CheckoutProblem(UNSUPPORTED_PRODUCT);
                    return retry(
                            () -> {
                                var people =
                                        read.execute(
                                                t -> {
                                                    auth(auth, s, "PLAN_PUBLISH", false);
                                                    return locks.participants(s.resourceScope());
                                                });
                                var parents =
                                        read.execute(
                                                t ->
                                                        locks.prepare(
                                                                bundle.plans().stream()
                                                                        .map(
                                                                                p ->
                                                                                        p.signature()
                                                                                                .variantId())
                                                                        .toList(),
                                                                bundle.stockCoverage().stream()
                                                                        .filter(
                                                                                c ->
                                                                                        c.material()
                                                                                                        .kind()
                                                                                                == MaterialKind
                                                                                                        .INGREDIENT)
                                                                        .map(
                                                                                c ->
                                                                                        c.material()
                                                                                                .masterId())
                                                                        .toList(),
                                                                bundle.stockCoverage().stream()
                                                                        .map(
                                                                                c ->
                                                                                        c.material()
                                                                                                .unitId())
                                                                        .toList()));
                                return write.execute(
                                        t -> {
                                            return commitPublication(
                                                    auth, key, expected, bundle, s, body, people,
                                                    parents,scheduled);
                                        });
                            });
                });
    }

    private void component(CheckoutPolicy.Settings s, UUID id, String kind, Object content) {
        String value = store.json(content);
        var existing =
                store.jdbc()
                        .queryForList(
                                "SELECT kind,payload::text payload FROM"
                                        + " checkout_evidence_components WHERE id=? AND scope_id=?",
                                id,
                                s.scope());
        if (existing.isEmpty())
            store.jdbc()
                    .update(
                            "INSERT INTO checkout_evidence_components VALUES (?,?,?,?::jsonb)",
                            id,
                            s.scope(),
                            kind,
                            value);
        else if (!kind.equals(existing.getFirst().get("kind"))
                || !Boolean.TRUE.equals(
                        store.jdbc()
                                .queryForObject(
                                        "SELECT payload=?::jsonb FROM checkout_evidence_components"
                                                + " WHERE id=? AND scope_id=?",
                                        Boolean.class,
                                        value,
                                        id,
                                        s.scope()))) throw new CheckoutProblem(REVISION_CONFLICT);
    }

    public Publication revoke(Authentication auth, String key, long expected) {
        outermost();
        CheckoutModel.key(key);
        if (expected < 0) throw CheckoutProblem.invalid();
        return run(
                () -> {
                    var s = policy.require();
                    String body = store.json(new Revoke(expected));
                    return retry(
                            () -> {
                                var people =
                                        read.execute(
                                                t -> {
                                                    auth(auth, s, "PLAN_PUBLISH", false);
                                                    return locks.participants(s.resourceScope());
                                                });
                                return write.execute(
                                        t -> {
                                            guards(auth, s, people);
                                            UUID actor = auth(auth, s, "PLAN_PUBLISH", true);
                                            var prior =
                                                    store.replay(
                                                            s.scope(),
                                                            actor.toString(),
                                                            "PLAN_REVOKED",
                                                            key,
                                                            body,
                                                            Publication.class);
                                            if (prior.isPresent()) return prior.get();
                                            var root =
                                                    store.one(
                                                            "SELECT revision FROM checkout_scopes"
                                                                    + " WHERE id=?",
                                                            s.scope());
                                            if (((Number) root.get("revision")).longValue()
                                                    != expected)
                                                throw new CheckoutProblem(REVISION_CONFLICT);
                                            store.quota(s.scope(), actor.toString());
                                            UUID effect = UUID.randomUUID();
                                            Instant at = store.now();
                                            store.jdbc()
                                                    .update(
                                                            "UPDATE checkout_scopes SET"
                                                                + " active_plan=NULL,revision=revision+1"
                                                                + " WHERE id=?",
                                                            s.scope());
                                            var result =
                                                    new Publication(
                                                            s.scope(), expected + 1, effect);
                                            complete(
                                                    s,
                                                    actor.toString(),
                                                    null,
                                                    "PLAN_REVOKED",
                                                    s.scope(),
                                                    expected + 1,
                                                    effect,
                                                    at,
                                                    key,
                                                    body,
                                                    result);
                                            auth(auth, s, "PLAN_PUBLISH", false);
                                            return result;
                                        });
                            });
                });
    }

    public Issued admitDelivery(Authentication auth,String key,Admission admission,UUID quote) {if(quote==null)throw CheckoutProblem.invalid();return admitInternal(auth,key,admission,quote,false);}
    public Issued admit(Authentication auth, String key, Admission admission) {return admitInternal(auth,key,admission,null,false);}
    public Issued admitScheduled(Authentication auth,String key,Admission admission){return admitInternal(auth,key,admission,null,true);}
    private Issued admitInternal(Authentication auth,String key,Admission admission,UUID deliveryQuote,boolean scheduledOnly) {
        outermost();
        CheckoutModel.key(key);
        if (admission == null) throw CheckoutProblem.invalid();
        return run(
                () -> {
                    var s = policy.require();
                    String body = scheduledOnly?store.json(List.of("DEMO_P03_1",admission)):deliveryQuote==null?store.json(admission):store.json(List.of(admission,deliveryQuote));
                    var replay =
                            read.execute(
                                    t -> {
                                        UUID a = auth(auth, s, "ADMIT", false);
                                        identities.requirePermission(auth, "CHECKOUT_OWN_CREATE");
                                        return store.replay(
                                                s.scope(),
                                                a.toString(),
                                                "ORDER_ADMITTED",
                                                key,
                                                body,
                                                Issued.class);
                                    });
                    if (replay.isPresent()) return replay.get();
                    return retry(
                            () -> {
                                var people =
                                        read.execute(
                                                t -> {
                                                    auth(auth, s, "ADMIT", false);
                                                    return locks.participants(s.resourceScope());
                                                });
                                var discovery =
                                        read.execute(
                                                t -> {
                                                    UUID a = auth(auth, s, "ADMIT", false);
                                                    identities.requirePermission(
                                                            auth, "CHECKOUT_OWN_CREATE");
                                                    // Receipt and mutable Cart discovery must use
                                                    // one RR snapshot. A peer may have committed
                                                    // after the initial fast-path receipt miss.
                                                    var original =
                                                            store.replay(
                                                                    s.scope(),
                                                                    a.toString(),
                                                                    "ORDER_ADMITTED",
                                                                    key,
                                                                    body,
                                                                    Issued.class);
                                                    if (original.isPresent())
                                                        return new AdmissionDiscovery(
                                                                original.get(), null);
                                                    return new AdmissionDiscovery(
                                                            null,
                                                            DemoDeliveryAdmission.capture(store,policy,auth,admission.request(),s,deliveryQuote,false,snapshots.capture(
                                                                    auth,
                                                                    admission.request(),
                                                                    s,
                                                                    false)));
                                                });
                                if (discovery.original() != null) return discovery.original();
                                if(scheduledOnly)ScheduledCakeContract.requireCake(discovery.prepared());
                                return write.execute(
                                        t -> {
                                            return commitAdmission(
                                                    auth,
                                                    key,
                                                    admission,
                                                    s,
                                                    body,
                                                    people,
                                                    discovery.prepared(),deliveryQuote,scheduledOnly);
                                        });
                            });
                });
    }

    private Need need(Bundle b, List<Item> items, BoundedPlanner.Allocation allocation) {
        if (allocation.job().equals("HANDOFF"))
            return b.policy().handoff().stream()
                    .filter(n -> n.id().equals(allocation.needId()))
                    .findFirst()
                    .orElseThrow(() -> new CheckoutProblem(DATA_UNAVAILABLE));
        // BoundedPlanner assigns the ordinal before sorting jobs; same variant may have several
        // option signatures.
        int ordinal =
                Integer.parseInt(allocation.job().substring(allocation.job().lastIndexOf(':') + 1));
        int offset = 0;
        for (var item : items) {
            if (ordinal < offset + item.quantity())
                return b.plans().stream()
                        .filter(p -> p.signature().equals(item.signature()))
                        .flatMap(p -> p.tasks().stream())
                        .flatMap(t -> t.needs().stream())
                        .filter(n -> n.id().equals(allocation.needId()))
                        .findFirst()
                        .orElseThrow(() -> new CheckoutProblem(DATA_UNAVAILABLE));
            offset += item.quantity();
        }
        throw new CheckoutProblem(DATA_UNAVAILABLE);
    }

    private List<BoundedPlanner.Pick> fefo(Input input, List<BoundedPlanner.Pick> original) {
        record Use(Material material, Instant until) {}
        record Key(UUID lot, Material material, Instant until) {}
        var demand = new HashMap<Use, BigDecimal>();
        for (var p : original)
            demand.merge(
                    new Use(p.material(), p.requiredUntil()),
                    new BigDecimal(p.amount()),
                    BigDecimal::add);
        var arrival = new HashMap<UUID, Instant>();
        for (var l : input.lots())
            arrival.put(
                    l.id(),
                    time(
                            store.one(
                                            "SELECT s.received_at FROM inventory_lots l JOIN"
                                                + " inventory_source_lines sl ON"
                                                + " sl.id=l.source_line_id JOIN inventory_sources s"
                                                + " ON s.id=sl.source_id WHERE l.id=?",
                                            l.id())
                                    .get("received_at")));
        var lots =
                input.lots().stream()
                        .sorted(
                                Comparator.comparing(Lot::expiresAt)
                                        .thenComparing(l -> arrival.get(l.id()))
                                        .thenComparing(l -> l.id().toString()))
                        .toList();
        var remaining = new HashMap<UUID, BigDecimal>();
        lots.forEach(l -> remaining.put(l.id(), quantity(l.remaining())));
        var result = new LinkedHashMap<Key, BigDecimal>();
        for (var u :
                demand.keySet().stream()
                        .sorted(
                                Comparator.comparing(Use::until)
                                        .thenComparing(u -> store.json(u.material())))
                        .toList()) {
            BigDecimal need = demand.get(u);
            for (var l : lots) {
                if (!l.material().equals(u.material())
                        || !l.usable()
                        || !l.expiresAt().isAfter(u.until())
                        || !l.qcUntil().isAfter(u.until())) continue;
                BigDecimal take = remaining.get(l.id()).min(need);
                if (take.signum() > 0) {
                    remaining.put(l.id(), remaining.get(l.id()).subtract(take));
                    need = need.subtract(take);
                    result.merge(new Key(l.id(), u.material(), u.until()), take, BigDecimal::add);
                }
                if (need.signum() == 0) break;
            }
            if (need.signum() != 0) throw new CheckoutProblem(NO_CAPACITY);
        }
        return result.entrySet().stream()
                .map(
                        e ->
                                new BoundedPlanner.Pick(
                                        e.getKey().lot(),
                                        e.getKey().material(),
                                        plain(e.getValue()),
                                        e.getKey().until()))
                .toList();
    }

    public OrderView readOrder(Authentication auth, UUID id) {
        outermost();
        if (id == null) throw CheckoutProblem.invalid();
        return run(
                () -> {
                    var s = policy.require();
                    return read.execute(
                            t -> {
                                store.scope(s);
                                identities.requirePermission(auth, "ORDER_OWN_READ");
                                UUID actor = identities.actor(auth);
                                var o =
                                        store.one(
                                                "SELECT * FROM checkout_orders WHERE id=? AND"
                                                        + " scope_id=? AND owner_id=?",
                                                id,
                                                s.scope(),
                                                actor);
                                var lines =
                                        store.jdbc()
                                                .queryForList(
                                                        "SELECT"
                                                            + " quantity,unit_vnd,line_vnd,snapshot->>'productName'"
                                                            + " product_name,snapshot->>'variantName'"
                                                            + " variant_name,snapshot->'options'"
                                                            + " options,snapshot->'texts' texts"
                                                            + " FROM checkout_order_items WHERE"
                                                            + " order_id=? ORDER BY id",
                                                        id);
                                var safe = new ArrayList<Map<String, Object>>();
                                for (var l : lines) {
                                    var m = new LinkedHashMap<String, Object>();
                                    m.put("productName", l.get("product_name"));
                                    m.put("variantName", l.get("variant_name"));
                                    m.put("quantity", l.get("quantity").toString());
                                    m.put("unitVnd", l.get("unit_vnd").toString());
                                    m.put("lineVnd", l.get("line_vnd").toString());
                                    m.put("options", l.get("options").toString());
                                    m.put("texts", l.get("texts").toString());
                                    safe.add(Collections.unmodifiableMap(m));
                                }
                                boolean overdue =
                                        "AWAITING_PAYMENT".equals(o.get("state"))
                                                && !time(o.get("expires_at")).isAfter(store.now());
                                return new OrderView(
                                        id,
                                        (String) o.get("state"),
                                        o.get("amount_vnd").toString(),
                                        time(o.get("created_at")),
                                        time(o.get("expires_at")),
                                        new Window(
                                                time(o.get("window_from")),
                                                time(o.get("window_until"))),
                                        safe,
                                        overdue);
                            });
                });
    }

    /** Owner-approved MIS15: own unpaid only, before the actual DB deadline; no financial disposition. */
    public Cancelled cancelOwn(Authentication authentication,String key,UUID orderId,long expectedVersion){
        outermost();CheckoutModel.key(key);
        if(orderId==null||expectedVersion<0)throw CheckoutProblem.invalid();
        return run(()->{
            var settings=policy.require();
            String body=store.json(List.of("DEMO_UNPAID_CANCEL_1",orderId,expectedVersion));
            return retry(()->{
                var participants=read.execute(tx->{
                    requireCancellationSchema();cancelActor(authentication,settings,false);
                    return locks.participants(settings.resourceScope());
                });
                return write.execute(tx->{
                    // The existing User-first protocol also locks the current actor; no late owner lock.
                    guards(authentication,settings,participants);requireCancellationSchema();
                    UUID actor=cancelActor(authentication,settings,true);
                    var prior=store.replay(settings.scope(),actor.toString(),"ORDER_CANCELLED",key,body,Cancelled.class);
                    if(prior.isPresent()){
                        cancelActor(authentication,settings,false);
                        return prior.get(); // Original success replay is valid after the order deadline.
                    }
                    var order=store.one("SELECT * FROM checkout_orders WHERE id=? AND scope_id=? AND owner_id=? FOR UPDATE",
                            orderId,settings.scope(),actor);
                    Instant deadline=time(order.get("expires_at")),at=store.now();
                    if(!"AWAITING_PAYMENT".equals(order.get("state"))||((Number)order.get("version")).longValue()!=expectedVersion
                            ||!deadline.isAfter(at))throw new CheckoutProblem(REVISION_CONFLICT);
                    if(store.jdbc().update("UPDATE checkout_orders SET state='CANCELLED',version=version+1 WHERE id=? AND scope_id=? AND owner_id=? AND state='AWAITING_PAYMENT' AND version=? AND expires_at>clock_timestamp()",
                            orderId,settings.scope(),actor,expectedVersion)!=1)throw new CheckoutProblem(REVISION_CONFLICT);
                    for(var allocation:store.jdbc().queryForList("SELECT lot_id,sum(quantity) quantity FROM checkout_stock_allocations WHERE order_id=? GROUP BY lot_id ORDER BY lot_id",orderId)){
                        int changed=store.jdbc().update("UPDATE inventory_balances SET held=held-?,version=version+1 WHERE lot_id=? AND scope_id=? AND held>=?",
                                allocation.get("quantity"),allocation.get("lot_id"),settings.inventoryScope(),allocation.get("quantity"));
                        if(changed!=1)throw new CheckoutProblem(SOURCE_CHANGED);
                    }
                    UUID effect=UUID.randomUUID();
                    var resources=store.jdbc().queryForList("SELECT DISTINCT resource_id FROM checkout_resource_allocations WHERE order_id=? ORDER BY resource_id",UUID.class,orderId);
                    occupancy.publish(settings,effect,resources);
                    long version=expectedVersion+1;
                    store.jdbc().update("INSERT INTO checkout_order_events VALUES (?,?,?,'CANCELLED',?)",orderId,settings.scope(),version,effect);
                    var result=new Cancelled(orderId,"CANCELLED",Long.toString(version),at,effect);
                    complete(settings,actor.toString(),null,"ORDER_CANCELLED",orderId,version,effect,at,key,body,result);
                    cancelActor(authentication,settings,false);
                    if(!deadline.isAfter(store.now()))throw new CheckoutProblem(REVISION_CONFLICT);
                    return result;
                });
            });
        });
    }

    private void requireCancellationSchema(){
        try{new vn.doancnpm.common.compatibility.SchemaCompatibility().requireUnpaidCancellation(store.jdbc());}
        catch(IllegalStateException unsupported){throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);}
    }

    private UUID cancelActor(Authentication authentication,CheckoutPolicy.Settings settings,boolean lock){
        UUID actor=auth(authentication,settings,"CANCEL_OWN",lock);
        // Existing own-checkout eligibility is not sufficient: an independent CANCEL_OWN scope grant is mandatory.
        identities.requirePermission(authentication,"CHECKOUT_OWN_CREATE");
        ScheduledCakeContract.verified(store,authentication);
        return actor;
    }

    public int expireDue(int limit) {
        outermost();
        if (limit < 1 || limit > 50) throw CheckoutProblem.invalid();
        return run(
                () -> {
                    var s = policy.require();
                    var ids =
                            read.execute(
                                    t -> {
                                        store.scope(s);
                                        store.machine(s, false);
                                        return store.jdbc()
                                                .queryForList(
                                                        "SELECT id FROM checkout_orders WHERE"
                                                            + " scope_id=? AND"
                                                            + " state='AWAITING_PAYMENT' AND"
                                                            + " expires_at<=clock_timestamp() ORDER"
                                                            + " BY expires_at,id LIMIT ?",
                                                        UUID.class,
                                                        s.scope(),
                                                        limit);
                                    });
                    int count = 0;
                    for (UUID id : ids) if (expireOne(s, id)) count++;
                    return count;
                });
    }

    private boolean expireOne(CheckoutPolicy.Settings s, UUID id) {
        return retry(
                () -> {
                    var links = read.execute(t -> locks.participants(s.resourceScope()));
                    var people =
                            read.execute(
                                    t -> {
                                        var set = new HashSet<>(links);
                                        set.add(
                                                (UUID)
                                                        store.one(
                                                                        "SELECT owner_id FROM"
                                                                                + " checkout_orders"
                                                                                + " WHERE id=? AND"
                                                                                + " scope_id=?",
                                                                        id,
                                                                        s.scope())
                                                                .get("owner_id"));
                                        return Set.copyOf(set);
                                    });
                    return write.execute(
                            t -> {
                                return commitExpiry(s, id, links, people);
                            });
                });
    }

    private void complete(
            CheckoutPolicy.Settings s,
            String actor,
            UUID service,
            String kind,
            UUID target,
            long version,
            UUID effect,
            Instant at,
            String key,
            String body,
            Object response) {
        store.jdbc()
                .update(
                        "INSERT INTO"
                            + " checkout_effects(id,scope_id,kind,actor_ref,service_id,target_id,completed_at,result_version)"
                            + " VALUES (?,?,?,?,?,?,?,?)",
                        effect,
                        s.scope(),
                        kind,
                        actor,
                        service,
                        target,
                        ts(at),
                        version);
        store.receipt(effect, s.scope(), actor, kind, key, body, response);
        audit.record(
                new BusinessAudit.Actor(actor),
                "C1_" + kind,
                "CHECKOUT_EFFECT",
                effect,
                "Internal engineering pickup command");
        store.jdbc().execute("SET CONSTRAINTS ALL IMMEDIATE");
    }

    private Publication commitPublication(
            Authentication auth,
            String key,
            long expected,
            Bundle bundle,
            CheckoutPolicy.Settings s,
            String body,
            Set<UUID> people,
            List<CheckoutLocks.Parent> parents,boolean scheduled) {

        guards(auth, s, people);
        UUID actor = auth(auth, s, "PLAN_PUBLISH", true);
        if(scheduled){identities.requirePermission(auth,"CATALOG_MANAGE");ScheduledCakeContract.verified(store,auth);ScheduledCakeContract.scope(store,s,true);}
        var prior =
                store.replay(
                        s.scope(),
                        actor.toString(),
                        "PLAN_PUBLISHED",
                        key,
                        body,
                        Publication.class);
        if (prior.isPresent()) return prior.get();
        locks.parents(parents);
        var root = store.one("SELECT revision FROM checkout_scopes" + " WHERE id=?", s.scope());
        if (((Number) root.get("revision")).longValue() != expected)
            throw new CheckoutProblem(REVISION_CONFLICT);
        for (var p : bundle.plans()) {
            var needs =
                    p.tasks().stream()
                            .flatMap(task -> task.needs().stream())
                            .map(Need::id)
                            .toList();
            if (new HashSet<>(needs).size() != needs.size()) throw CheckoutProblem.invalid();
            var v =
                    store.one(
                            "SELECT p.type,r.current_version_id"
                                    + " FROM product_variants v"
                                    + " JOIN products p ON"
                                    + " p.id=v.product_id LEFT JOIN"
                                    + " recipes r ON"
                                    + " r.variant_id=v.id WHERE"
                                    + " v.id=?",
                            p.signature().variantId());
            if (!p.kind().name().equals(v.get("type"))
                    || !Objects.equals(
                            p.signature().recipeVersionId(), v.get("current_version_id")))
                throw new CheckoutProblem(REVISION_CONFLICT);
            component(s, p.versionId(), "PLAN", p);
        }
        component(s, bundle.policy().versionId(), "POLICY", bundle.policy());
        store.quota(s.scope(), actor.toString());
        UUID effect = UUID.randomUUID();
        Instant at = store.now();
        if (bundle.validFrom().isAfter(at) || !bundle.validUntil().isAfter(at))
            throw new CheckoutProblem(DATA_UNAVAILABLE);
        store.jdbc()
                .update(
                        "INSERT INTO"
                            + " checkout_plan_versions(id,scope_id,revision,publisher_id,payload,digest,effect_id,component_count)"
                            + " VALUES (?,?,?,?,?::jsonb,?,?,?)",
                        bundle.versionId(),
                        s.scope(),
                        expected + 1,
                        actor,
                        store.json(bundle),
                        policy.mac("c1:bundle:v1", store.json(bundle)),
                        effect,
                        bundle.plans().size() + 1);
        for (UUID id :
                java.util.stream.Stream.concat(
                                bundle.plans().stream().map(Plan::versionId),
                                java.util.stream.Stream.of(bundle.policy().versionId()))
                        .toList())
            store.jdbc()
                    .update(
                            "INSERT INTO" + " checkout_plan_components" + " VALUES (?,?,?)",
                            bundle.versionId(),
                            s.scope(),
                            id);
        store.jdbc()
                .update(
                        "UPDATE checkout_scopes SET"
                                + " active_plan=?,revision=revision+1"
                                + " WHERE id=?",
                        bundle.versionId(),
                        s.scope());
        if(scheduled)ScheduledCakeContract.mark(store,s,bundle);
        var result = new Publication(bundle.versionId(), expected + 1, effect);
        complete(
                s,
                actor.toString(),
                null,
                "PLAN_PUBLISHED",
                bundle.versionId(),
                expected + 1,
                effect,
                at,
                key,
                body,
                result);
        auth(auth, s, "PLAN_PUBLISH", false);
        if(scheduled)ScheduledCakeContract.scope(store,s,false);
        if (!bundle.validUntil().isAfter(store.now())) throw new CheckoutProblem(DATA_UNAVAILABLE);
        return result;
    }

    private Issued commitAdmission(
            Authentication auth,
            String key,
            Admission admission,
            CheckoutPolicy.Settings s,
            String body,
            Set<UUID> people,
            CheckoutSnapshot.Frame prepared,UUID deliveryQuote,boolean scheduledOnly) {

        guards(auth, s, people);
        UUID actor = auth(auth, s, "ADMIT", true);
        var prior =
                store.replay(
                        s.scope(), actor.toString(), "ORDER_ADMITTED", key, body, Issued.class);
        if (prior.isPresent()) return prior.get();
        store.machine(s, true);
        locks.cart(admission.request().cartId());
        locks.parents(prepared.parents());
        var f = DemoDeliveryAdmission.capture(store,policy,auth,admission.request(),s,deliveryQuote,true,snapshots.capture(auth, admission.request(), s, true));
        if(scheduledOnly)ScheduledCakeContract.requireCake(f);
        policy.validateAdmission(admission.request(), f);
        if (!f.bundle().versionId().equals(admission.planVersion())
                || !same(f.consent(), admission.consentDigest())
                || !Long.toString(f.total()).equals(admission.expectedTotalVnd()))
            throw new CheckoutProblem(CONSENT_REQUIRED);
        store.quota(s.scope(), actor.toString());
        Instant at = store.now(), expiry = at.plusSeconds(1800);
        store.machineThrough(s, expiry);
        if (Boolean.TRUE.equals(
                store.jdbc()
                        .queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM"
                                        + " checkout_orders WHERE"
                                        + " scope_id=? AND"
                                        + " state='AWAITING_PAYMENT'"
                                        + " AND expires_at<=?)",
                                Boolean.class,
                                s.scope(),
                                ts(at)))) throw new CheckoutProblem(DATA_UNAVAILABLE);

        var p = f.bundle().policy();
        Instant earliest =
                p.productionNotBefore().isAfter(expiry) ? p.productionNotBefore() : expiry;
        var derived =
                new Policy(
                        p.versionId(),
                        p.evidenceRef(),
                        earliest,
                        p.searchStepSeconds(),
                        p.maxCandidates(),
                        p.searchBudget(),
                        p.windowMeaning(),
                        p.handoff(),
                        ScheduledCakeContract.gate(f,expiry,earliest));
        var b = f.bundle();
        var bounded =
                new Bundle(
                        b.scopeId(),
                        b.versionId(),
                        b.evidenceRef(),
                        b.validFrom(),
                        b.validUntil(),
                        derived,
                        b.plans(),
                        b.stockCoverage(),
                        b.resources());
        var in = f.input();
        var input =
                new Input(
                        at,
                        in.horizonFrom(),
                        in.horizonUntil(),
                        bounded,
                        in.items(),
                        in.resources(),
                        in.lots(),
                        in.service());
        var search = new BoundedPlanner().search(input, List.of(admission.request().window()));
        if (search.status() != Status.CANDIDATE_FOUND)
            throw new CheckoutProblem(
                    search.status() == Status.SEARCH_LIMIT_REACHED
                            ? SEARCH_LIMIT
                            : search.status() == Status.DATA_UNAVAILABLE
                                    ? DATA_UNAVAILABLE
                                    : NO_CAPACITY);
        var picks = fefo(input, search.picks());
        UUID order = UUID.randomUUID(), effect = UUID.randomUUID();
        var jdbc = store.jdbc();
        var frozen=new LinkedHashMap<String,Object>();frozen.put("admission",admission);frozen.put("lines",f.lines());frozen.put("work",search.work());frozen.put("productionNotBefore",earliest);frozen.put("sourceWitnesses",f.witnesses());
        Instant firstWork=search.work().stream().map(BoundedPlanner.Work::start).min(Comparator.naturalOrder()).orElseThrow(()->new CheckoutProblem(DATA_UNAVAILABLE));
        if(ScheduledCakeContract.hasCake(f))frozen.put("scheduledCake",ScheduledCakeContract.orderSnapshot(f,expiry,firstWork));
        Map<String,Object> shipping=deliveryQuote==null?null:DemoDeliveryAdmission.quote(store,auth,admission.request(),s,deliveryQuote,true);
        if(shipping!=null)frozen.put("delivery",DemoDeliveryAdmission.snapshot(shipping));
        jdbc.update(
                "INSERT INTO"
                    + " checkout_orders(id,scope_id,owner_id,cart_id,cart_version,plan_id,consent_digest,amount_vnd,item_count,state,version,created_at,expires_at,window_from,window_until,consent_snapshot,stock_count,resource_count)"
                    + " VALUES (?,?,?,?,?,?,?,?,?,'AWAITING_PAYMENT',0,?,?,?,?,?::jsonb,?,?)",
                order,
                s.scope(),
                actor,
                admission.request().cartId(),
                admission.request().cartVersion(),
                b.versionId(),
                f.consent(),
                f.total(),
                f.lines().size(),
                ts(at),
                ts(expiry),
                ts(search.window().start()),
                ts(search.window().end()),
                store.json(frozen),
                picks.size(),
                search.allocations().size());
        ScheduledCakeContract.admission(store,s,order,f,expiry,firstWork);
        if(shipping!=null)jdbc.update("INSERT INTO delivery_admissions VALUES(?,?,?,?,?::jsonb)",order,s.scope(),deliveryQuote,shipping.get("fee_vnd"),shipping.get("snapshot").toString());
        for (var line : f.lines()) {
            var price = line.price();
            long unit = Long.parseLong(price.unitPriceVnd());
            jdbc.update(
                    "INSERT INTO checkout_order_items VALUES" + " (?,?,?,?,?,?,?,?::jsonb)",
                    UUID.randomUUID(),
                    order,
                    price.variantId(),
                    price.recipeVersionId(),
                    line.quantity(),
                    unit,
                    Math.multiplyExact(unit, line.quantity()),
                    store.json(price));
        }
        for (var pick : picks) {
            jdbc.update(
                    "INSERT INTO checkout_stock_allocations" + " VALUES (?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(),
                    order,
                    s.scope(),
                    s.inventoryScope(),
                    pick.lotId(),
                    pick.material().unitId(),
                    new BigDecimal(pick.amount()),
                    ts(pick.requiredUntil()));
            jdbc.update(
                    "UPDATE inventory_balances SET"
                            + " held=held+?,version=version+1 WHERE"
                            + " lot_id=? AND scope_id=?",
                    new BigDecimal(pick.amount()),
                    pick.lotId(),
                    s.inventoryScope());
        }
        for (var a : search.allocations()) {
            var need = need(b, in.items(), a);
            jdbc.update(
                    "INSERT INTO checkout_resource_allocations"
                            + " VALUES"
                            + " (?,?,?,?,?,?,?,?,?,?,?::jsonb)",
                    UUID.randomUUID(),
                    order,
                    s.scope(),
                    s.resourceScope(),
                    a.resource(),
                    a.job(),
                    a.needId(),
                    ts(a.from()),
                    ts(a.until()),
                    a.units(),
                    store.json(need.skills()));
        }
        occupancy.publish(
                s,
                effect,
                search.allocations().stream().map(BoundedPlanner.Allocation::resource).toList());
        jdbc.update("DELETE FROM cart_items WHERE cart_id=?", admission.request().cartId());
        jdbc.update(
                "UPDATE carts SET"
                        + " version=version+1,updated_at=clock_timestamp()"
                        + " WHERE id=?",
                admission.request().cartId());
        jdbc.update(
                "INSERT INTO checkout_order_events VALUES" + " (?,?,0,'AWAITING_PAYMENT',?)",
                order,
                s.scope(),
                effect);
        var result =
                new Issued(
                        order,
                        "AWAITING_PAYMENT",
                        Long.toString(f.total()),
                        at,
                        expiry,
                        search.window(),
                        effect);
        complete(
                s,
                actor.toString(),
                null,
                "ORDER_ADMITTED",
                order,
                0,
                effect,
                at,
                key,
                body,
                result);
        if(ScheduledCakeContract.hasCake(f))ScheduledCakeContract.marked(store,s,f.bundle(),true);
        auth(auth, s, "ADMIT", false);
        store.readGrants(actor, s, false);
        identities.requirePermission(auth, "CHECKOUT_OWN_CREATE");
        if(deliveryQuote!=null)DemoDeliveryAdmission.quote(store,auth,admission.request(),s,deliveryQuote,true);
        if (!expiry.isAfter(store.now()) || !b.validUntil().isAfter(store.now()))
            throw new CheckoutProblem(REVISION_CONFLICT);
        return result;
    }

    private boolean commitExpiry(
            CheckoutPolicy.Settings s, UUID id, Set<UUID> links, Set<UUID> people) {

        locks.machineSubjects(people);
        locks.guards(s.inventoryScope(), s.resourceScope(), links);
        store.machine(s, true);
        store.scope(s);
        // Re-discovery never acquires a late User. Owner plus current links
        // must match preparation.
        var current = new HashSet<>(locks.participants(s.resourceScope()));
        var o =
                store.one(
                        "SELECT * FROM checkout_orders WHERE id=? AND" + " scope_id=? FOR UPDATE",
                        id,
                        s.scope());
        current.add((UUID) o.get("owner_id"));
        if (!current.equals(people)) throw new CheckoutProblem(REVISION_CONFLICT);
        if (!"AWAITING_PAYMENT".equals(o.get("state"))
                || time(o.get("expires_at")).isAfter(store.now())) return false;
        UUID effect = UUID.randomUUID();
        Instant at = store.now();
        store.jdbc()
                .update(
                        "UPDATE checkout_orders SET"
                                + " state='EXPIRED',version=version+1 WHERE"
                                + " id=?",
                        id);
        for (var a :
                store.jdbc()
                        .queryForList(
                                "SELECT lot_id,sum(quantity) quantity FROM"
                                        + " checkout_stock_allocations WHERE"
                                        + " order_id=? GROUP BY lot_id ORDER BY"
                                        + " lot_id",
                                id))
            store.jdbc()
                    .update(
                            "UPDATE inventory_balances SET"
                                    + " held=held-?,version=version+1 WHERE"
                                    + " lot_id=? AND scope_id=?",
                            a.get("quantity"),
                            a.get("lot_id"),
                            s.inventoryScope());
        var resources =
                store.jdbc()
                        .queryForList(
                                "SELECT DISTINCT resource_id FROM"
                                        + " checkout_resource_allocations WHERE"
                                        + " order_id=? ORDER BY resource_id",
                                UUID.class,
                                id);
        occupancy.publish(s, effect, resources);
        store.jdbc()
                .update(
                        "INSERT INTO checkout_order_events VALUES" + " (?,?,1,'EXPIRED',?)",
                        id,
                        s.scope(),
                        effect);
        complete(
                s,
                "SYSTEM",
                s.expiryService(),
                "ORDER_EXPIRED",
                id,
                1,
                effect,
                at,
                "expire:" + id,
                id.toString(),
                new Publication(id, 1, effect));
        store.machine(s, false);
        return true;
    }
}
