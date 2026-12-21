package vn.doancnpm.checkout.infrastructure;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import vn.doancnpm.identity.application.IdentityWriteFence;

import java.util.*;

/** Caller-owned write protocol. No C/O, late User, blocking Cart or blocking Catalog edge. */
@Component
public class CheckoutLocks {
    public static class CurrentnessChanged extends IllegalStateException {
        public CurrentnessChanged(String message) {
            super(message);
        }
    }

    public record Parent(String table, UUID id, Map<String, Object> witness) {
        @Override
        public String toString() {
            return "CheckoutParent[restricted]";
        }
    }

    private static final List<String> TABLES =
            List.of(
                    "categories",
                    "products",
                    "product_variants",
                    "recipes",
                    "measurement_units",
                    "ingredients");
    private final JdbcTemplate jdbc;
    private final IdentityWriteFence identities;

    public CheckoutLocks(JdbcTemplate jdbc, IdentityWriteFence identities) {
        this.jdbc = jdbc;
        this.identities = identities;
    }

    public Set<UUID> participants(UUID resourceScope) {
        var result =
                new HashSet<>(
                        jdbc.queryForList(
                                "SELECT user_id FROM resource_account_links WHERE scope_id=? AND"
                                        + " state='ACTIVE' ORDER BY user_id",
                                UUID.class,
                                resourceScope));
        if (result.size() > 2000) throw new IllegalStateException("Checkout participant bound");
        return Set.copyOf(result);
    }

    public void users(Authentication actor, Collection<UUID> subjects) {
        identities.lock(actor, subjects);
    }

    /** Machine subjects are identities, not permission to impersonate those users. */
    public void machineSubjects(Collection<UUID> subjects) {
        jdbc.execute("SET LOCAL lock_timeout='5s'");
        jdbc.execute("SET LOCAL statement_timeout='15s'");
        var ids = new HashSet<>(subjects);
        if (ids.contains(null) || ids.size() > 2001)
            throw new IllegalArgumentException("Invalid subjects");
        if (!ids.isEmpty())
            jdbc.queryForList(
                    "SELECT id FROM users WHERE id IN ("
                            + String.join(",", Collections.nCopies(ids.size(), "?"))
                            + ") ORDER BY id FOR UPDATE",
                    ids.toArray());
    }

    public void guards(UUID inventoryScope, UUID resourceScope, Set<UUID> prepared) {
        if (jdbc.queryForList(
                                "SELECT id FROM inventory_scopes WHERE id=? FOR UPDATE",
                                inventoryScope)
                        .isEmpty()
                || jdbc.queryForList(
                                "SELECT id FROM resource_scopes WHERE id=? FOR UPDATE",
                                resourceScope)
                        .isEmpty()) throw new IllegalStateException("Missing checkout scopes");
        if (!prepared.equals(participants(resourceScope)))
            throw new CurrentnessChanged("Checkout participants changed; reprepare");
    }

    public void cart(UUID id) {
        if (jdbc.queryForList("SELECT id FROM carts WHERE id=? FOR UPDATE NOWAIT", id).isEmpty())
            throw new IllegalStateException("Missing cart");
    }

    public List<Parent> prepare(
            Collection<UUID> variants, Collection<UUID> materials, Collection<UUID> units) {
        Map<String, SortedSet<UUID>> ids = new LinkedHashMap<>();
        TABLES.forEach(t -> ids.put(t, new TreeSet<>(Comparator.comparing(UUID::toString))));
        ids.get("product_variants").addAll(variants);
        ids.get("ingredients").addAll(materials);
        ids.get("measurement_units").addAll(units);
        for (UUID variant : variants) {
            var v = row("product_variants", variant, false);
            UUID product = (UUID) v.get("product_id");
            ids.get("products").add(product);
            ids.get("categories").add((UUID) row("products", product, false).get("category_id"));
            for (var recipe :
                    jdbc.queryForList("SELECT * FROM recipes WHERE variant_id=?", variant)) {
                ids.get("recipes").add((UUID) recipe.get("id"));
                if (recipe.get("current_version_id") != null)
                    ids.get("ingredients")
                            .addAll(
                                    jdbc.queryForList(
                                            "SELECT ingredient_id FROM recipe_lines WHERE"
                                                    + " recipe_version_id=? ORDER BY ingredient_id",
                                            UUID.class,
                                            recipe.get("current_version_id")));
            }
        }
        for (UUID ingredient : ids.get("ingredients"))
            ids.get("measurement_units")
                    .add((UUID) row("ingredients", ingredient, false).get("unit_id"));
        int count = ids.values().stream().mapToInt(Set::size).sum();
        if (count > 1500) throw new IllegalArgumentException("Checkout parent bound");
        var parents = new ArrayList<Parent>();
        ids.forEach(
                (t, values) ->
                        values.forEach(id -> parents.add(new Parent(t, id, row(t, id, false)))));
        return List.copyOf(parents);
    }

    private Map<String, Object> row(String table, UUID id, boolean lock) {
        if (!TABLES.contains(table)) throw new IllegalArgumentException("Invalid checkout parent");
        var values =
                jdbc.queryForList(
                        "SELECT * FROM "
                                + table
                                + " WHERE id=?"
                                + (lock ? " FOR SHARE NOWAIT" : ""),
                        id);
        if (values.isEmpty()) throw new IllegalStateException("Missing checkout parent");
        return Collections.unmodifiableMap(new LinkedHashMap<>(values.getFirst()));
    }

    public void parents(List<Parent> parents) {
        for (var parent : parents)
            if (!row(parent.table(), parent.id(), true).equals(parent.witness()))
                throw new CurrentnessChanged("Checkout catalog changed; reconsent");
    }
}
