package vn.doancnpm.checkout.infrastructure;

import static vn.doancnpm.capacity.domain.PlannerModel.*;
import static vn.doancnpm.checkout.domain.CheckoutProblem.Code.*;
import static vn.doancnpm.checkout.infrastructure.CheckoutStore.time;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import vn.doancnpm.capacity.domain.*;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.domain.*;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.inventory.application.InventoryPolicy;
import vn.doancnpm.inventory.infrastructure.InventoryStore;
import vn.doancnpm.resources.application.ResourcePolicy;
import vn.doancnpm.resources.domain.*;
import vn.doancnpm.resources.infrastructure.ResourceStore;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Scalar caller-owned reader: one RR preview, or current RC facts under certified writer locks. */
@Repository
public class CheckoutSnapshot {
    public record Line(int quantity, CatalogSelectionService.PriceSnapshot price) {}

    public record Frame(
            Instant at,
            Bundle bundle,
            Input input,
            List<Line> lines,
            long total,
            boolean changed,
            String consent,
            List<CheckoutLocks.Parent> parents,
            List<String> witnesses) {
        @Override
        public String toString() {
            return "CheckoutFrame[restricted]";
        }
    }

    private final JdbcTemplate jdbc;
    private final CheckoutStore store;
    private final CheckoutPolicy policy;
    private final CheckoutLocks locks;
    private final IdentityWriteFence identity;
    private final CartStore carts;
    private final CatalogSelectionService catalog;
    private final InventoryPolicy inventoryPolicy;
    private final ResourcePolicy resourcePolicy;
    private final InventoryStore inventory;
    private final ResourceStore resources;

    public CheckoutSnapshot(
            JdbcTemplate jdbc,
            CheckoutStore store,
            CheckoutPolicy policy,
            CheckoutLocks locks,
            IdentityWriteFence identity,
            CartStore carts,
            CatalogSelectionService catalog,
            InventoryPolicy inventoryPolicy,
            ResourcePolicy resourcePolicy,
            InventoryStore inventory,
            ResourceStore resources) {
        this.jdbc = jdbc;
        this.store = store;
        this.policy = policy;
        this.locks = locks;
        this.identity = identity;
        this.carts = carts;
        this.catalog = catalog;
        this.inventoryPolicy = inventoryPolicy;
        this.resourcePolicy = resourcePolicy;
        this.inventory = inventory;
        this.resources = resources;
    }

    public Bundle bundle(CheckoutPolicy.Settings s) {
        var rows =
                jdbc.queryForList(
                        "SELECT v.payload::text payload FROM checkout_scopes s JOIN"
                            + " checkout_plan_versions v ON v.id=s.active_plan AND v.scope_id=s.id"
                            + " WHERE s.id=?",
                        s.scope());
        if (rows.isEmpty()) throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);
        return store.decode((String) rows.getFirst().get("payload"), Bundle.class);
    }

    public Frame capture(
            Authentication auth,
            CheckoutModel.Request request,
            CheckoutPolicy.Settings s,
            boolean writer) {
        return capture(auth, request, s, writer, false);
    }

    /** C2 scalar read port: the same transaction timestamp throughout its one RR snapshot. */
    public Frame captureSnapshot(
            Authentication auth, CheckoutModel.Request request, CheckoutPolicy.Settings s) {
        return capture(auth, request, s, false, true);
    }

    private Frame capture(
            Authentication auth,
            CheckoutModel.Request request,
            CheckoutPolicy.Settings s,
            boolean writer,
            boolean snapshotClock) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Caller transaction required");
        if (!writer
                && (!TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                        || !Integer.valueOf(4)
                                .equals(
                                        TransactionSynchronizationManager
                                                .getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Preview requires one RR snapshot");
        Instant at = snapshotClock ? store.snapshotTime() : store.now();
        identity.requirePermission(auth, "CHECKOUT_OWN_CREATE");
        UUID actor = identity.actor(auth);
        store.scope(s);
        if (!inventoryPolicy.require().fixedScope().equals(s.inventoryScope())
                || !resourcePolicy.require().fixedScope().equals(s.resourceScope())
                || !inventoryPolicy.require().finishedUnitId().equals(s.finishedUnit()))
            throw new CheckoutProblem(FORBIDDEN);
        store.readGrants(actor, s, writer);
        var cart = carts.find(actor, null);
        if (cart == null || !cart.id().equals(request.cartId()))
            throw new CheckoutProblem(NOT_FOUND);
        if (cart.version() != request.cartVersion() || !cart.expiresAt().isAfter(at))
            throw new CheckoutProblem(REVISION_CONFLICT);
        var bundle = bundle(s);
        if(!bundle.scopeId().equals(s.resourceScope()))throw new CheckoutProblem(UNSUPPORTED_PRODUCT);
        boolean scheduled=ScheduledCakeContract.marked(store,s,bundle,writer);
        if(scheduled)ScheduledCakeContract.verified(store,auth);
        if (bundle.validFrom().isAfter(at) || !bundle.validUntil().isAfter(at))
            throw new CheckoutProblem(DATA_UNAVAILABLE);
        var rows =
                jdbc.queryForList(
                        "SELECT variant_id,quantity,canonical_selection::text"
                            + " selection,last_snapshot::text saved FROM cart_items WHERE cart_id=?"
                            + " ORDER BY id LIMIT 21",
                        cart.id());
        if (rows.isEmpty() || rows.size() > 20) throw new CheckoutProblem(REVISION_CONFLICT);
        var items = new ArrayList<Item>();
        var lines = new ArrayList<Line>();
        long total = 0;
        boolean changed = false;
        int count = 0;
        for (var row : rows) {
            int quantity = ((Number) row.get("quantity")).intValue();
            count = Math.addExact(count, quantity);
            if (quantity < 1 || quantity > 10 || count > 50) throw CheckoutProblem.invalid();
            var selection = carts.decode((String) row.get("selection"), CartSelection.class);
            selection =
                    CartSelection.of(selection.variantId(), selection.choices(), selection.texts());
            if (!selection.variantId().equals(row.get("variant_id")))
                throw new CheckoutProblem(DATA_UNAVAILABLE);
            for (var b :
                    List.of(
                            new Object[] {"option_groups", 10},
                            new Object[] {"option_values", 500},
                            new Object[] {"option_exclusions", 1000}))
                if (jdbc.queryForObject(
                                "SELECT count(*) FROM (SELECT 1 FROM "
                                        + b[0]
                                        + " WHERE variant_id=? LIMIT "
                                        + (((Integer) b[1]) + 1)
                                        + ") b",
                                Integer.class,
                                selection.variantId())
                        > (Integer) b[1]) throw new CheckoutProblem(DATA_UNAVAILABLE);
            // preview's REQUIRED propagation joins RC here; certified parents protect all aggregate
            // versions.
            var price =
                    catalog.preview(selection.variantId(), selection.choices(), selection.texts());
            var kind = ProductKind.valueOf(price.type().name());
            if (kind == ProductKind.SCHEDULED_CUSTOM_CAKE && !scheduled)
                throw new CheckoutProblem(UNSUPPORTED_PRODUCT);
            total = Money.add(total, Money.multiply(Money.parse(price.unitPriceVnd()), quantity));
            changed |=
                    !store.json(price)
                            .equals(
                                    store.json(
                                            carts.decode(
                                                    (String) row.get("saved"),
                                                    CatalogSelectionService.PriceSnapshot.class)));
            var signature =
                    new Signature(
                            selection.variantId(),
                            price.recipeVersionId(),
                            price.options().stream()
                                    .map(c -> new Choice(c.valueId(), c.quantity()))
                                    .toList(),
                            price.texts().stream()
                                    .map(CatalogSelectionService.SelectedText::groupId)
                                    .toList());
            var recipe = new ArrayList<RecipeLine>();
            if (kind != ProductKind.FINISHED_STOCK_CAKE) {
                var rr =
                        jdbc.queryForList(
                                "SELECT l.ingredient_id,l.quantity,i.unit_id,i.active,v.status FROM"
                                    + " recipe_lines l JOIN recipe_versions v ON"
                                    + " v.id=l.recipe_version_id JOIN ingredients i ON"
                                    + " i.id=l.ingredient_id WHERE l.recipe_version_id=? ORDER BY"
                                    + " l.ingredient_id LIMIT 201",
                                price.recipeVersionId());
                if (rr.isEmpty() || rr.size() > 200) throw new CheckoutProblem(DATA_UNAVAILABLE);
                for (var line : rr) {
                    if (!Boolean.TRUE.equals(line.get("active"))
                            || !"PUBLISHED".equals(line.get("status")))
                        throw new CheckoutProblem(DATA_UNAVAILABLE);
                    recipe.add(
                            new RecipeLine(
                                    new Material(
                                            MaterialKind.INGREDIENT,
                                            (UUID) line.get("ingredient_id"),
                                            (UUID) line.get("unit_id")),
                                    plain((BigDecimal) line.get("quantity"))));
                }
            }
            items.add(new Item(signature, kind, quantity, recipe));
            lines.add(new Line(quantity, price));
        }
        var revisions = new ArrayList<String>();
        var needed = BoundedPlanner.materials(bundle, items);
        var lots = lots(needed, s.inventoryScope(), s.finishedUnit(), revisions);
        var service = resources.calendar(s.resourceScope(), "SERVICE", null);
        if (service == null) throw new CheckoutProblem(DATA_UNAVAILABLE);
        var resourceRows =
                resourceInputs(
                        bundle,
                        items,
                        s.resourceScope(),
                        request.from(),
                        request.until(),
                        revisions);
        var input =
                new Input(
                        at,
                        request.from(),
                        request.until(),
                        bundle,
                        items,
                        resourceRows,
                        lots,
                        segments(service.segments()));
        var parent =
                locks.prepare(
                        items.stream().map(i -> i.signature().variantId()).toList(),
                        needed.stream()
                                .filter(m -> m.kind() == MaterialKind.INGREDIENT)
                                .map(Material::masterId)
                                .toList(),
                        needed.stream().map(Material::unitId).toList());
        String consent =
                policy.mac(
                        "c1:consent:v1",
                        store.json(
                                List.of(
                                        actor,
                                        request,
                                        bundle.versionId(),
                                        Long.toString(total),
                                        lines)));
        return new Frame(
                at,
                bundle,
                input,
                List.copyOf(lines),
                total,
                changed,
                consent,
                parent,
                List.copyOf(revisions));
    }

    /** Preserve retained allocations while accounting for their positive, once-only physical use. */
    private BigDecimal committed(UUID lot) {
        String projection="SELECT (SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations a JOIN checkout_orders o ON o.id=a.order_id WHERE a.lot_id=? AND o.state='PAID_PENDING_REVIEW')";
        var parameters=new ArrayList<Object>();parameters.add(lot);
        for(String table:List.of("operation_consumptions","fulfillment_issues","delivery_issues")) {
            if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(current_schema()||'."+table+"') IS NOT NULL",Boolean.class))) {
                projection+="-(SELECT coalesce(sum(used.quantity),0) FROM "+table+" used JOIN checkout_stock_allocations a ON a.id=used.allocation_id WHERE a.lot_id=?)";
                parameters.add(lot);
            }
        }
        return jdbc.queryForObject(projection,BigDecimal.class,parameters.toArray());
    }

    private List<Lot> lots(
            List<Material> needed, UUID scope, UUID finishedUnit, List<String> revisions) {
        var result = new ArrayList<Lot>();
        for (var material : needed) {
            if (material.kind() == MaterialKind.FINISHED && !material.unitId().equals(finishedUnit))
                throw new CheckoutProblem(DATA_UNAVAILABLE);
            var rows =
                    jdbc.queryForList(
                            """
                            SELECT l.id,l.unit_id,b.on_hand,b.held,b.committed,b.frozen,b.version balance_version,
                                   q.version qc_version,q.event_id qc_event,e.outcome,e.valid_until,sl.expires_at,sl.ingredient_id,sl.variant_id,
                                   i.active ingredient_active,i.unit_id ingredient_unit,v.active variant_active,p.type,mu.dimension,
                                   r.state,ps.receipt_id posted_receipt
                            FROM inventory_lots l JOIN inventory_source_lines sl ON sl.id=l.source_line_id
                            JOIN inventory_receipts r ON r.id=l.receipt_id LEFT JOIN inventory_posted_sources ps ON ps.receipt_id=r.id
                            LEFT JOIN inventory_balances b ON b.lot_id=l.id LEFT JOIN inventory_qc q ON q.lot_id=l.id
                            LEFT JOIN inventory_qc_events e ON e.id=q.event_id LEFT JOIN ingredients i ON i.id=sl.ingredient_id
                            LEFT JOIN product_variants v ON v.id=sl.variant_id LEFT JOIN products p ON p.id=v.product_id
                            LEFT JOIN measurement_units mu ON mu.id=l.unit_id
                            WHERE l.scope_id=? AND
                            """
                                    + (material.kind() == MaterialKind.INGREDIENT
                                            ? "sl.ingredient_id"
                                            : "sl.variant_id")
                                    + "=? ORDER BY l.id LIMIT 501",
                            scope,
                            material.masterId());
            if (result.size() + rows.size() > 500) throw new CheckoutProblem(DATA_UNAVAILABLE);
            for (var row : rows) {
                if (!material.unitId().equals(row.get("unit_id"))
                        || row.get("on_hand") == null
                        || row.get("qc_version") == null
                        || !"POSTED".equals(row.get("state"))
                        || row.get("posted_receipt") == null)
                    throw new CheckoutProblem(DATA_UNAVAILABLE);
                boolean master =
                        material.kind() == MaterialKind.INGREDIENT
                                ? Boolean.TRUE.equals(row.get("ingredient_active"))
                                        && material.unitId().equals(row.get("ingredient_unit"))
                                : Boolean.TRUE.equals(row.get("variant_active"))
                                        && "FINISHED_STOCK_CAKE".equals(row.get("type"))
                                        && "COUNT".equals(row.get("dimension"));
                BigDecimal owned =
                        jdbc.queryForObject(
                                "SELECT coalesce(sum(a.quantity),0) FROM checkout_stock_allocations"
                                        + " a JOIN checkout_orders o ON o.id=a.order_id WHERE"
                                        + " a.lot_id=? AND o.state='AWAITING_PAYMENT'",
                                BigDecimal.class,
                                row.get("id"));
                BigDecimal committed = committed((UUID)row.get("id"));
                if (owned.compareTo((BigDecimal) row.get("held")) != 0
                        || committed.compareTo((BigDecimal) row.get("committed")) != 0)
                    throw new CheckoutProblem(SOURCE_CHANGED);
                BigDecimal remaining =
                        ((BigDecimal) row.get("on_hand"))
                                .subtract((BigDecimal) row.get("held"))
                                .subtract((BigDecimal) row.get("committed"));
                result.add(
                        new Lot(
                                (UUID) row.get("id"),
                                material,
                                plain(remaining),
                                time(row.get("expires_at")),
                                time(row.get("valid_until")),
                                master
                                        && !Boolean.TRUE.equals(row.get("frozen"))
                                        && "ACCEPTED".equals(row.get("outcome"))));
                revisions.add("lot:" + carts.json(row));
            }
        }
        return List.copyOf(result);
    }

    private List<Resource> resourceInputs(
            Bundle bundle,
            List<Item> items,
            UUID scope,
            Instant from,
            Instant until,
            List<String> revisions) {
        var needed = new HashSet<UUID>();
        bundle.policy().handoff().forEach(n -> needed.addAll(n.candidates()));
        for (var item : items) {
            var plan =
                    bundle.plans().stream()
                            .filter(p -> p.signature().equals(item.signature()))
                            .findFirst()
                            .orElseThrow(PlannerProblem::evidence);
            plan.tasks().forEach(t -> t.needs().forEach(n -> needed.addAll(n.candidates())));
        }
        if (needed.size() > 100) throw new CheckoutProblem(DATA_UNAVAILABLE);
        var result = new ArrayList<Resource>();
        int segmentCount = 0;
        var production = resources.calendar(scope, "PRODUCTION", null);
        if (production == null) throw new CheckoutProblem(DATA_UNAVAILABLE);
        revisions.add("production:" + carts.json(production.root()));
        for (UUID id : needed.stream().sorted(Comparator.comparing(UUID::toString)).toList()) {
            var root = resources.resource(id, scope);
            String kind = (String) root.get("kind");
            var local =
                    resources.calendar(
                            scope,
                            kind.equals("STAFF")
                                    ? "STAFF_SHIFT"
                                    : kind.equals("STORAGE") ? "STORAGE" : "EQUIPMENT",
                            id);
            var occupancy = resources.occupancy(id, scope, from, until);
            if (local == null || occupancy == null) throw new CheckoutProblem(DATA_UNAVAILABLE);
            var capacity = new ArrayList<Segment>();
            var points =
                    new ArrayList<>(
                            CalendarMath.boundaries(
                                    from,
                                    until,
                                    List.of(production.segments(), local.segments()),
                                    true));
            String account = kind.equals("STAFF") ? resources.accountState(id, scope) : "CURRENT";
            if (account.equals("UNKNOWN")) throw new CheckoutProblem(DATA_UNAVAILABLE);
            for (int i = 0; i < points.size() - 1; i++) {
                Instant a = points.get(i), b = points.get(i + 1);
                var p = CalendarMath.at(production.segments(), a, b);
                var l = CalendarMath.at(local.segments(), a, b);
                if (p == null || l == null) throw new CheckoutProblem(DATA_UNAVAILABLE);
                int units = p.units() > 0 ? l.units() : 0;
                if (Boolean.TRUE.equals(root.get("frozen")) || !account.equals("CURRENT"))
                    units = 0;
                capacity.add(new Segment(a, b, units));
            }
            var qualifications = new ArrayList<Qualification>();
            if (kind.equals("STAFF")) {
                var entries = resources.qualifications(id, scope);
                if (entries == null) throw new CheckoutProblem(DATA_UNAVAILABLE);
                for (var q : entries) {
                    Instant a = time(q.get("valid_from")), b = time(q.get("valid_until"));
                    a = a.isBefore(from) ? from : a;
                    b = b.isAfter(until) ? until : b;
                    if (b.isAfter(a))
                        qualifications.add(
                                new Qualification(
                                        (UUID) q.get("skill_ref"),
                                        ((Number) q.get("level")).intValue(),
                                        a,
                                        b));
                }
                revisions.add("qualifications:" + CartSelection.hash(carts.json(entries)));
            }
            segmentCount += capacity.size() + occupancy.segments().size() + qualifications.size();
            if (segmentCount > 2000) throw new CheckoutProblem(DATA_UNAVAILABLE);
            result.add(
                    new Resource(
                            id,
                            (UUID) root.get("physical_ref"),
                            ResourceKind.valueOf(kind),
                            ((Number) root.get("units")).intValue(),
                            capacity,
                            segments(occupancy.segments()),
                            qualifications));
            revisions.add("resource:" + carts.json(root));
            revisions.add("calendar:" + carts.json(local.root()));
            revisions.add("occupancy:" + carts.json(occupancy.publication()));
            revisions.add("account:" + account);
            if (kind.equals("STAFF"))
                revisions.add("links:" + carts.json(resources.links(id, scope)));
        }
        return List.copyOf(result);
    }

    private List<Segment> segments(List<ResourceCommand.Segment> values) {
        return values.stream().map(s -> new Segment(s.start(), s.end(), s.units())).toList();
    }
}
