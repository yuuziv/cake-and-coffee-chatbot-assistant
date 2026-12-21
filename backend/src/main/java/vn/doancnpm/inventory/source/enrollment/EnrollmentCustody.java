package vn.doancnpm.inventory.source.enrollment;

import java.time.Instant;
import java.util.UUID;
import java.nio.file.Path;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.doancnpm.inventory.source.enrollment.EnrollmentManifest.Envelope;

/** Required independent offline evidence/revocation authority; no production adapter supplied.
 * load retrieves the exact sealed envelope from controlled private custody, not application rows.
 * requireCurrent must authenticate root and signer purpose authorization, traceable ownership/person
 * verification procedure and accountable verifier, all proof references/facts and owner approvals.
 * It must bind the custody occurrence to the exact two payload hashes, reject substitutions,
 * check durable current root/grant/occurrence/proof revocations and bounded feed freshness using
 * PostgreSQL time, and lock authoritative state until transaction commit. No boolean client claim,
 * checksum, certificate or signature alone proves those physical-world assertions.
 * Both methods use local authoritative reads inside the caller's transaction: no network, writes,
 * raw-document logging, synthetic fallback or trust derived from a normal application account. */
public interface EnrollmentCustody {
    /** Reviewed external operator integration, discovered through ServiceLoader. No provider ships
     * in the normal artifact. Implementations are installed code, never selected by a CLI class name.
     * authorizeConnection must authenticate independent target authorization BEFORE any requested
     * connection: endpoint/TLS policy, scope/store, root fingerprint and authorization reference.
     * requireAuthorizedTarget must compare live physical cluster/database/schema identity with that
     * independent authorization, check freshness/revocation and retain its fence through commit.
     * A URL, label, config value or application DB row alone is never authorization. */
    interface OperatorProvider {
        void authorizeConnection(OperatorRequest request);
        void requireAuthorizedTarget(OperatorRequest request,OperatorTarget actual,JdbcTemplate jdbc,Instant at);
        EnrollmentCustody bind(OperatorRequest request,JdbcTemplate jdbc);
    }
    record OperatorRequest(UUID scope,UUID store,String rootFingerprint,String jdbcUrl,String schema,
            String databaseUser,UUID targetAuthorization,Path providerConfiguration){}
    record OperatorTarget(String systemIdentifier,String databaseOid,String databaseName,String schemaOid,
            String schemaName,int postgresMajor){}

    Envelope load(UUID occurrence);
    void requireCurrent(OfflineEnrollmentVerifier.Verified verified,Instant at);
}
