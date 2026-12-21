package vn.doancnpm.inventory.source.enrollment;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.EdECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.inventory.source.enrollment.EnrollmentManifest.*;
import static vn.doancnpm.inventory.source.enrollment.EnrollmentProblem.Code.*;
import static vn.doancnpm.inventory.source.enrollment.EnrollmentManifest.PURPOSE;

/** Pinned Ed25519 root -> purpose/store-scoped signer authorization -> exact enrollment manifest.
 * No self-signed root in the envelope, algorithm negotiation, key generation or normal activation. */
public final class OfflineEnrollmentVerifier {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public static final String GRANT_DOMAIN="doancnpm:store-enrollment:authorization:v1\n";
    public static final String MANIFEST_DOMAIN="doancnpm:store-enrollment:manifest:v1\n";
    private final UUID scope,store;
    private final PublicKey root;
    private final EnrollmentCustody custody;
    public record Verified(Authorization authorization,Manifest manifest,String authorizationHash,String manifestHash,String rootFingerprint){
        @Override public String toString(){return "VerifiedOfflineEnrollment[restricted]";}
    }
    public OfflineEnrollmentVerifier(UUID scope,UUID store,PublicKey independentlyConfiguredRoot,EnrollmentCustody custody){
        this.scope=scope;this.store=store;this.root=independentlyConfiguredRoot;this.custody=custody;
    }
    private static EnrollmentProblem problem(EnrollmentProblem.Code code){return new EnrollmentProblem(code);}
    private static void required(Object...values){for(var v:values)if(v==null)throw problem(INPUT_INVALID);}
    private static void time(Instant from,Instant until){
        required(from,until);
        for(var t:List.of(from,until))if(t.getNano()%1000!=0||t.isBefore(Instant.parse("0001-01-01T00:00:00Z"))||t.isAfter(Instant.parse("9999-12-31T23:59:59Z")))throw problem(INPUT_INVALID);
        if(!until.isAfter(from))throw problem(INPUT_INVALID);
    }
    private static boolean ed25519(PublicKey key){return key instanceof EdECPublicKey ed&&ed.getParams().getName().equals("Ed25519");}
    private static void signature(PublicKey key,String domain,String payload,String encoded){
        try{
            if(encoded==null||encoded.length()!=88||!ed25519(key))throw problem(SIGNATURE_INVALID);
            byte[] bytes=Base64.getDecoder().decode(encoded);if(bytes.length!=64)throw problem(SIGNATURE_INVALID);
            var check=Signature.getInstance("Ed25519");check.initVerify(key);check.update((domain+payload).getBytes(StandardCharsets.UTF_8));
            if(!check.verify(bytes))throw problem(SIGNATURE_INVALID);
        }catch(GeneralSecurityException|IllegalArgumentException e){throw problem(SIGNATURE_INVALID);}
    }
    private static <T>T parse(String raw,Class<T> type){
        if(raw==null||raw.getBytes(StandardCharsets.UTF_8).length>32768)throw problem(INPUT_INVALID);
        try{
            var tree=JSON.readTree(raw);if(!tree.isObject()||!tree.path("version").isTextual()||!tree.path("purpose").isTextual())throw problem(INPUT_INVALID);
            checkIntegers(tree);return JSON.treeToValue(tree,type);
        }catch(EnrollmentProblem e){throw e;}catch(RuntimeException e){throw problem(INPUT_INVALID);}
    }
    private static void checkIntegers(JsonNode node){
        if(node.isObject())for(String key:node.propertyNames()){
            var value=node.get(key);if((key.equals("revision")||key.equals("epoch")||key.equals("ownerEpoch"))&&(!value.isIntegralNumber()||!value.canConvertToLong()))throw problem(INPUT_INVALID);
            if(Set.of("validFrom","validUntil","issuedAt","expiresAt").contains(key)&&!value.isTextual())throw problem(INPUT_INVALID);
            checkIntegers(value);
        }else if(node.isArray())for(var value:node)checkIntegers(value);
    }
    public static String sha256(String payload){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));}catch(GeneralSecurityException e){throw new IllegalStateException(e);}}
    public Verified authenticate(Envelope envelope){
        if(scope==null||store==null||root==null||custody==null||!ed25519(root))throw problem(CONFIGURATION_UNAVAILABLE);
        required(envelope);Authorization a=parse(envelope.authorizationJson(),Authorization.class);
        signature(root,GRANT_DOMAIN,envelope.authorizationJson(),envelope.authorizationSignature());
        required(a.id(),a.scope(),a.store(),a.operatorPerson(),a.signerPublicKey(),a.procedure());time(a.validFrom(),a.validUntil());
        if(!"1".equals(a.version())||!PURPOSE.equals(a.purpose()))throw problem(PURPOSE_DENIED);
        if(!scope.equals(a.scope())||!store.equals(a.store()))throw problem(SCOPE_DENIED);
        PublicKey signer;
        try{if(a.signerPublicKey().length()>128)throw problem(INPUT_INVALID);signer=KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(a.signerPublicKey())));}
        catch(GeneralSecurityException|IllegalArgumentException e){throw problem(SIGNATURE_INVALID);}
        Manifest m=parse(envelope.manifestJson(),Manifest.class);
        signature(signer,MANIFEST_DOMAIN,envelope.manifestJson(),envelope.manifestSignature());
        validate(a,m);
        return new Verified(a,m,sha256(envelope.authorizationJson()),sha256(envelope.manifestJson()),sha256(Base64.getEncoder().encodeToString(root.getEncoded())));
    }
    private void validate(Authorization a,Manifest m){
        required(m.occurrence(),m.issuedAt(),m.custody(),m.procedure(),m.verifier(),m.store(),m.people(),m.members());time(m.validFrom(),m.expiresAt());
        if(!"1".equals(m.version())||!PURPOSE.equals(m.purpose()))throw problem(PURPOSE_DENIED);
        var s=m.store();required(s.id(),s.scope(),s.store(),s.owner(),s.ownerPerson(),s.root(),s.approval());
        if(!scope.equals(s.scope())||!store.equals(s.store()))throw problem(SCOPE_DENIED);
        if(!m.occurrence().equals(s.id())||!a.id().equals(s.root())||!a.operatorPerson().equals(m.verifier())||!a.procedure().equals(m.procedure())
                ||s.revision()<1||s.ownerEpoch()<0||m.issuedAt().isBefore(m.validFrom())||!m.issuedAt().isBefore(m.expiresAt())
                ||m.validFrom().isBefore(a.validFrom())||m.expiresAt().isAfter(a.validUntil()))throw problem(INPUT_INVALID);
        time(m.validFrom(),s.validUntil());if(s.validUntil().isAfter(m.expiresAt())||m.people().isEmpty()||m.people().size()>3||m.members().size()>2)throw problem(INPUT_INVALID);
        var accounts=new HashMap<UUID,EnrollmentManifest.PersonEntry>();var ids=new HashSet<UUID>();ids.add(s.id());
        for(var p:m.people()){
            required(p,p.fact());var f=p.fact();required(f.id(),f.account(),f.person(),f.proof());time(p.validFrom(),f.validUntil());
            if(f.revision()<1||f.epoch()<0||!ids.add(f.id())||accounts.put(f.account(),p)!=null||f.person().equals(f.account())
                    ||f.person().equals(a.operatorPerson())||f.account().equals(a.operatorPerson())||p.validFrom().isBefore(m.validFrom())||f.validUntil().isAfter(m.expiresAt()))throw problem(INPUT_INVALID);
        }
        var owner=accounts.get(s.owner());if(owner==null||!owner.fact().person().equals(s.ownerPerson())||owner.fact().epoch()!=s.ownerEpoch())throw problem(INPUT_INVALID);
        var capabilities=new HashSet<String>();var dutyPeople=new HashSet<UUID>();
        for(var e:m.members()){
            required(e,e.fact());var f=e.fact();required(f.id(),f.scope(),f.account(),f.capability(),f.storeEnrollment(),f.personBinding(),f.approvedBy(),f.approval());time(e.validFrom(),f.validUntil());
            var person=accounts.get(f.account());
            if(person==null||f.revision()<1||!ids.add(f.id())||!f.scope().equals(scope)||!f.storeEnrollment().equals(s.id())||!f.personBinding().equals(person.fact().id())
                    ||!f.approvedBy().equals(s.owner())||f.account().equals(s.owner())||person.fact().person().equals(s.ownerPerson())
                    ||!Set.of("SOURCE_RECORD_V1","SOURCE_APPROVE_V1").contains(f.capability())||!capabilities.add(f.capability())||!dutyPeople.add(person.fact().person())
                    ||e.validFrom().isBefore(m.validFrom())||f.validUntil().isAfter(m.expiresAt()))throw problem(INPUT_INVALID);
        }
    }
    /** Must be invoked after Users/scope fencing and again in beforeCommit. Provider retains locks. */
    public void requireCurrent(Verified v,Instant at){
        var a=v.authorization();var m=v.manifest();
        if(at.isBefore(a.validFrom())||!at.isBefore(a.validUntil())||at.isBefore(m.issuedAt())||at.isBefore(m.validFrom())||!at.isBefore(m.expiresAt())||!at.isBefore(m.store().validUntil()))throw problem(ENROLLMENT_EXPIRED);
        for(var p:m.people())if(at.isBefore(p.validFrom())||!at.isBefore(p.fact().validUntil()))throw problem(ENROLLMENT_EXPIRED);
        for(var member:m.members())if(at.isBefore(member.validFrom())||!at.isBefore(member.fact().validUntil()))throw problem(ENROLLMENT_EXPIRED);
        custody.requireCurrent(v,at);
    }
    public Verified load(UUID occurrence,Instant at){
        if(custody==null)throw problem(CONFIGURATION_UNAVAILABLE);
        var verified=authenticate(custody.load(occurrence));if(!occurrence.equals(verified.manifest().occurrence()))throw problem(PROOF_UNVERIFIED);
        requireCurrent(verified,at);return verified;
    }
}
