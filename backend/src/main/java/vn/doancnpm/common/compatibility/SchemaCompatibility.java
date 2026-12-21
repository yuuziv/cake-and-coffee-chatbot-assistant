package vn.doancnpm.common.compatibility;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Finite, read-only schema gate; never grants execution or substitutes for artifact custody. */
@org.springframework.stereotype.Component
public final class SchemaCompatibility {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SQL = resource("observe.sql");
    private static final JsonNode EXPECTED = JSON.readTree(resource("v11.json"));
    private static final JsonNode REFUNDS = JSON.readTree(resource("v12-simulation-refunds.json"));
    private static final JsonNode ORDERS = JSON.readTree(resource("v13-demo-operations.json"));
    private static final JsonNode WORK = JSON.readTree(resource("v14-demo-operations.json"));
    private static final JsonNode MATERIAL = JSON.readTree(resource("v15-demo-operations.json"));
    private static final JsonNode PICKUP = JSON.readTree(resource("v16-demo-operations.json"));
    private static final JsonNode DELIVERY_ADMISSION = JSON.readTree(resource("v17-demo-operations.json"));
    private static final JsonNode DISPATCH = JSON.readTree(resource("v18-demo-operations.json"));
    private static final JsonNode OUTCOME = JSON.readTree(resource("v19-demo-operations.json"));
    private static final JsonNode REPORTS = JSON.readTree(resource("v20-demo-operations.json"));
    private static final JsonNode CAKES = JSON.readTree(resource("v21-demo-operations.json"));
    private static final JsonNode CAKE_WORK = JSON.readTree(resource("v22-demo-operations.json"));
    private static final JsonNode UNPAID_CANCEL = JSON.readTree(resource("v23-demo-unpaid-cancellation.json"));
    private static final JsonNode SOURCE_ISSUER = JSON.readTree(resource("v24-source-issuer.json"));
    private static final JsonNode SOURCE_TRUST = JSON.readTree(resource("v25-source-trust.json"));
    public SchemaCompatibility() {}

    /** Separate engineering extension; never broadens synthetic/optional execution contracts. */
    public void requireSourceIssuer(JdbcTemplate jdbc) {
        var actual=observe(jdbc);
        if (!matches(actual, SOURCE_ISSUER) && !matches(actual, SOURCE_TRUST)) unavailable();
    }

    public void requireSourceTrust(JdbcTemplate jdbc) {
        if (!matches(observe(jdbc), SOURCE_TRUST)) unavailable();
    }

    public void verify(JdbcTemplate jdbc) {
        var actual=observe(jdbc);
        if (!matches(actual,EXPECTED) && !matches(actual,REFUNDS) && !matches(actual,ORDERS) && !matches(actual,WORK) && !matches(actual,MATERIAL) && !matches(actual,PICKUP) && !matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();
    }
    public void requireSimulationRefunds(JdbcTemplate jdbc) {
        var actual=observe(jdbc);
        if (!matches(actual,REFUNDS) && !matches(actual,ORDERS) && !matches(actual,WORK) && !matches(actual,MATERIAL) && !matches(actual,PICKUP) && !matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();
    }
    public void requireOperations(JdbcTemplate jdbc) {
        var actual=observe(jdbc);if (!matches(actual,ORDERS) && !matches(actual,WORK) && !matches(actual,MATERIAL) && !matches(actual,PICKUP) && !matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();
    }
    public void requireAssignedWork(JdbcTemplate jdbc) {var actual=observe(jdbc);if (!matches(actual,WORK) && !matches(actual,MATERIAL) && !matches(actual,PICKUP) && !matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireMaterialWork(JdbcTemplate jdbc) {var actual=observe(jdbc);if (!matches(actual,MATERIAL) && !matches(actual,PICKUP) && !matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requirePickup(JdbcTemplate jdbc) {var actual=observe(jdbc);if (!matches(actual,PICKUP) && !matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireDeliveryAdmission(JdbcTemplate jdbc) {var actual=observe(jdbc);if (!matches(actual,DELIVERY_ADMISSION) && !matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireDeliveryDispatch(JdbcTemplate jdbc) {var actual=observe(jdbc);if (!matches(actual,DISPATCH) && !matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireScheduledAdmission(JdbcTemplate jdbc){var actual=observe(jdbc);if(!matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireScheduledWork(JdbcTemplate jdbc){var actual=observe(jdbc);if(!matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireUnpaidCancellation(JdbcTemplate jdbc){if(!matches(observe(jdbc),UNPAID_CANCEL)) unavailable();}
    public void requireOwnerReports(JdbcTemplate jdbc){var actual=observe(jdbc);if(!matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    public void requireDeliveryOutcome(JdbcTemplate jdbc) {var actual=observe(jdbc);if (!matches(actual,OUTCOME) && !matches(actual,REPORTS) && !matches(actual,CAKES) && !matches(actual,CAKE_WORK) && !matches(actual,UNPAID_CANCEL)) unavailable();}
    private static JsonNode observe(JdbcTemplate jdbc) {
        String value=jdbc.queryForObject(SQL,String.class);
        return value==null ? JSON.readTree("null") : JSON.readTree(value);
    }
    private static void unavailable() { throw new IllegalStateException("Exact reviewed schema contract required"); }

    private static String resource(String name) {
        try (var input = new ClassPathResource("compatibility/" + name).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Compatibility resource unavailable", e);
        }
    }

    private static boolean matches(JsonNode actual, JsonNode expected) {
        if (!actual.isObject() || actual.size() != 5) return false;
        for (String field : new String[]{"protocol", "pgMajor", "objects", "migrations"})
            if (!expected.get(field).equals(actual.get(field))) return false;
        for (var digest : expected.get("catalogSha256"))
            if (digest.equals(actual.get("catalogSha256"))) return true;
        return false;
    }

    /** Invoke inside the command's transaction; do not cache across migrations or restores. */
    public static void requireSyntheticV11(JdbcTemplate jdbc) {
        String observed = jdbc.queryForObject(SQL, String.class);
        if (observed == null || !matches(JSON.readTree(observed),EXPECTED))
            throw new IllegalStateException("Exact synthetic V11 contract required");
    }
}
