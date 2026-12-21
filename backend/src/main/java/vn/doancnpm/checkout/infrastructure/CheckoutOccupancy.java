package vn.doancnpm.checkout.infrastructure;

import static vn.doancnpm.checkout.domain.CheckoutProblem.Code.*;
import static vn.doancnpm.checkout.infrastructure.CheckoutStore.*;

import org.springframework.stereotype.Component;

import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.domain.CheckoutProblem;
import vn.doancnpm.resources.infrastructure.ResourceStore;

import java.time.Instant;
import java.util.*;

/**
 * Immutable external base + every unreleased C1 booking, published under V8 scope guard in same TX.
 */
@Component
public class CheckoutOccupancy {
    private record Span(Instant from, Instant until, int units) {}

    private final CheckoutStore store;
    private final ResourceStore resources;

    public CheckoutOccupancy(CheckoutStore store, ResourceStore resources) {
        this.store = store;
        this.resources = resources;
    }

    public void publish(CheckoutPolicy.Settings settings, UUID effect, Collection<UUID> ids) {
        publish(settings,effect,ids,0);
    }
    public void publishFulfillment(CheckoutPolicy.Settings settings,UUID effect,Collection<UUID> ids){publish(settings,effect,ids,1);}
    public void publishDeliveryCollection(CheckoutPolicy.Settings settings,UUID effect,Collection<UUID> ids){publish(settings,effect,ids,2);}
    private void publish(CheckoutPolicy.Settings settings, UUID effect, Collection<UUID> ids,int publicationKind) {
        var jdbc = store.jdbc();
        boolean pickup=Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(current_schema()||'.fulfillments') IS NOT NULL",Boolean.class));
        boolean delivery=Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(current_schema()||'.delivery_collections') IS NOT NULL",Boolean.class));
        String released=pickup?" AND NOT EXISTS(SELECT 1 FROM fulfillments f WHERE f.order_id=o.id) ":" ";
        if(delivery)released+=" AND NOT EXISTS(SELECT 1 FROM delivery_collections c WHERE c.order_id=o.id) ";
        for (UUID id :
                ids.stream().distinct().sorted(Comparator.comparing(UUID::toString)).toList()) {
            var root =
                    store.one(
                            "SELECT * FROM resources WHERE id=? AND scope_id=?",
                            id,
                            settings.resourceScope());
            var current =
                    store.one(
                            "SELECT c.version,c.version_id FROM resource_occupancy_current c WHERE"
                                    + " c.resource_id=? AND c.scope_id=?",
                            id,
                            settings.resourceScope());
            var bases =
                    jdbc.queryForList(
                            "SELECT * FROM checkout_resource_bases WHERE resource_id=?", id);
            UUID base;
            if (bases.isEmpty()) {
                base = (UUID) current.get("version_id");
                jdbc.update(
                        "INSERT INTO checkout_resource_bases VALUES (?,?,?,?)",
                        id,
                        settings.scope(),
                        settings.resourceScope(),
                        base);
            } else {
                String provenance="SELECT version_id FROM checkout_occupancy_publications WHERE version_id=? AND resource_id=?";
                var parameters=new ArrayList<Object>(List.of(current.get("version_id"),id));
                if(pickup){provenance+=" UNION ALL SELECT version_id FROM fulfillment_occupancy_publications WHERE version_id=? AND resource_id=?";parameters.addAll(List.of(current.get("version_id"),id));}
                if(delivery){provenance+=" UNION ALL SELECT version_id FROM delivery_occupancy_publications WHERE version_id=? AND resource_id=?";parameters.addAll(List.of(current.get("version_id"),id));}
                if (!settings.scope().equals(bases.getFirst().get("scope_id"))||jdbc.queryForList(provenance,parameters.toArray()).isEmpty())throw new CheckoutProblem(SOURCE_CHANGED);
                base = (UUID) bases.getFirst().get("version_id");
            }
            var coverage =
                    store.one(
                            "SELECT effective_from,effective_until FROM resource_occupancy_versions"
                                    + " WHERE id=?",
                            base);
            Instant from = time(coverage.get("effective_from")),
                    until = time(coverage.get("effective_until"));
            var spans = new ArrayList<Span>();
            for (var s : resources.segments("resource_occupancy_segments", base))
                spans.add(new Span(s.start(), s.end(), s.units()));
            var rows =
                    jdbc.queryForList(
                            "SELECT a.start_at,a.end_at,a.units FROM checkout_resource_allocations"
                                    + " a JOIN checkout_orders o ON o.id=a.order_id WHERE"
                                    + " a.resource_id=? AND o.state IN ('AWAITING_PAYMENT','PAID_PENDING_REVIEW') "+released+" ORDER BY"
                                    + " a.start_at,a.end_at,a.id",
                            id);
            for (var r : rows)
                spans.add(
                        new Span(
                                time(r.get("start_at")),
                                time(r.get("end_at")),
                                ((Number) r.get("units")).intValue()));
            var points = new TreeSet<Instant>();
            points.add(from);
            points.add(until);
            for (var s : spans) {
                if (s.from().isBefore(from) || s.until().isAfter(until))
                    throw new CheckoutProblem(SOURCE_CHANGED);
                points.add(s.from());
                points.add(s.until());
            }
            // Bound raw endpoints, so removing ANY subset at expiry can never overflow V8 segment
            // bounds.
            if (points.size() > 101) throw new CheckoutProblem(DATA_UNAVAILABLE);
            var p = new ArrayList<>(points);
            var segments = new ArrayList<Span>();
            int cap = ((Number) root.get("units")).intValue();
            for (int i = 0; i < p.size() - 1; i++) {
                Instant a = p.get(i), b = p.get(i + 1);
                int units = 0;
                for (var s : spans)
                    if (!s.from().isAfter(a) && !s.until().isBefore(b))
                        units = Math.addExact(units, s.units());
                if (units > cap) throw new CheckoutProblem(NO_CAPACITY);
                if (units == 0) continue;
                if (!segments.isEmpty()
                        && segments.getLast().until().equals(a)
                        && segments.getLast().units() == units) {
                    var prior = segments.removeLast();
                    segments.add(new Span(prior.from(), b, units));
                } else segments.add(new Span(a, b, units));
            }
            UUID publication = UUID.randomUUID();
            long version = ((Number) current.get("version")).longValue() + 1;
            jdbc.update(
                    "INSERT INTO resource_occupancy_versions VALUES (?,?,?,?,?,?,?,?)",
                    publication,
                    id,
                    settings.resourceScope(),
                    version,
                    ts(from),
                    ts(until),
                    segments.size(),
                    effect);
            int n = 0;
            for (var s : segments)
                jdbc.update(
                        "INSERT INTO resource_occupancy_segments VALUES (?,?,?,?,?)",
                        publication,
                        ++n,
                        ts(s.from()),
                        ts(s.until()),
                        s.units());
            jdbc.update(
                    "INSERT INTO "+(publicationKind==2?"delivery_occupancy_publications":publicationKind==1?"fulfillment_occupancy_publications":"checkout_occupancy_publications")+" VALUES (?,?,?)",
                    publication,
                    id,
                    effect);
            jdbc.update(
                    "UPDATE resource_occupancy_current SET version_id=?,version=version+1 WHERE"
                            + " resource_id=? AND scope_id=?",
                    publication,
                    id,
                    settings.resourceScope());
        }
    }
}
