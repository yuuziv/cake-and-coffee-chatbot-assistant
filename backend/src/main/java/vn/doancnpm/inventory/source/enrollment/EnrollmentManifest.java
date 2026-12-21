package vn.doancnpm.inventory.source.enrollment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.doancnpm.inventory.source.SourceTrustFacts.*;

/** Closed v1 offline protocol. Exact UTF-8 JSON bytes are signed, not reserialized for verification.
 * Person IDs are independently verified identifiers, not account IDs. Members are explicit proof
 * authorizations; import never creates V24 authority grants, application roles or permissions. */
public final class EnrollmentManifest {
    private EnrollmentManifest(){}
    public static final String PURPOSE="STORE_SOURCE_ENROLLMENT_V1";
    public record Envelope(String authorizationJson,String authorizationSignature,String manifestJson,String manifestSignature){
        @Override public String toString(){return "SignedEnrollmentEnvelope[restricted]";}
    }
    public record Authorization(String version,String purpose,UUID id,UUID scope,UUID store,
            UUID operatorPerson,String signerPublicKey,UUID procedure,Instant validFrom,Instant validUntil){
        @Override public String toString(){return "EnrollmentAuthorization[restricted]";}
    }
    public record PersonEntry(Person fact,Instant validFrom){}
    public record MemberEntry(Membership fact,Instant validFrom){}
    public record Manifest(String version,String purpose,UUID occurrence,Instant issuedAt,Instant validFrom,
            Instant expiresAt,UUID custody,UUID procedure,UUID verifier,Store store,
            List<PersonEntry> people,List<MemberEntry> members){
        public Manifest {people=List.copyOf(people);members=List.copyOf(members);}
        @Override public String toString(){return "EnrollmentManifest[restricted]";}
    }
}
