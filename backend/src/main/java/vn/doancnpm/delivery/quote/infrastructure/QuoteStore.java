package vn.doancnpm.delivery.quote.infrastructure;

import java.math.BigDecimal;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Repository;
import vn.doancnpm.delivery.authority.application.AuthorityProtection;
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.authority.infrastructure.*;
import vn.doancnpm.delivery.quote.application.QuoteCapability;
import vn.doancnpm.delivery.quote.domain.*;
import vn.doancnpm.delivery.quote.domain.QuoteResult.*;
import vn.doancnpm.identity.application.IdentityWriteFence;

/** Restricted persistence boundary; never returns raw protected packets to a caller. */
@Repository
public class QuoteStore {
    public record Source(UUID scope, UUID publication, long publicationVersion, UUID shop, UUID shopRevision,
                         UUID shopReview, UUID destination, UUID revision, UUID review, UUID consent,
                         long destinationVersion, BigDecimal shopPin, BigDecimal destinationPin,
                         BigDecimal solver, BigDecimal model, BigDecimal datum, Instant validFrom,
                         Instant cap, String token) {
        @Override public String toString() { return "QuoteSource[restricted]"; }
    }
    public record Calculation(Source source, BigDecimal centre, DistanceUncertainty uncertainty,
                              DistanceUncertainty.Interval interval,
                              vn.doancnpm.delivery.domain.DistanceFeePolicy.Assessment assessment) {
        @Override public String toString() { return "QuoteCalculation[restricted]"; }
    }
    private final JdbcTemplate jdbc;
    private final AuthorityStore authority;
    private final AuthoritySupport support;
    private final AuthorityProtection protection;
    private final IdentityWriteFence identities;
    public QuoteStore(JdbcTemplate jdbc, AuthorityStore authority, AuthoritySupport support,
                      AuthorityProtection protection, IdentityWriteFence identities) {
        this.jdbc=jdbc;this.authority=authority;this.support=support;this.protection=protection;this.identities=identities;
    }
    public JdbcTemplate jdbc() { return jdbc; }
    public Instant now() { return authority.now(); }
    public UUID authorize(Authentication auth, QuoteCapability capability) {
        identities.requirePermission(auth,capability.name());UUID actor=identities.actor(auth);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM users u JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id WHERE u.id=? AND u.email_verified_at IS NOT NULL AND r.code='CUSTOMER')",Boolean.class,actor)))
            throw new QuoteProblem(QuoteProblem.Code.FORBIDDEN);
        return actor;
    }
    public void owned(UUID actor, UUID scope, UUID destination) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_locations WHERE id=? AND owner_id=? AND scope_id=? AND kind='DESTINATION')",Boolean.class,destination,actor,scope))) throw QuoteProblem.missing();
    }
    private void ownedReference(UUID actor, String table, UUID reference) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM "+table+" r JOIN delivery_locations l ON l.id=r.location_id WHERE r.id=? AND l.owner_id=?)",Boolean.class,reference,actor))) throw QuoteProblem.missing();
    }
    public Source source(UUID actor, UUID scope, QuoteRequest request, boolean lock) {
        owned(actor,scope,request.destinationId());
        ownedReference(actor,"delivery_location_revisions",request.destinationRevisionId());
        ownedReference(actor,"delivery_location_reviews",request.reviewId());
        ownedReference(actor,"delivery_location_consents",request.consentId());
        if(lock) {
            jdbc.queryForList("SELECT id FROM delivery_authority_scopes WHERE id=? FOR UPDATE",scope);
            jdbc.queryForList("SELECT id FROM delivery_locations WHERE scope_id=? AND (id=? OR kind='SHOP') ORDER BY id FOR UPDATE",scope,request.destinationId());
        }
        var destination=authority.root(request.destinationId(),false);
        if(destination.version()!=request.expectedDestinationVersion()||!destination.revision().equals(request.destinationRevisionId())||!Objects.equals(destination.review(),request.reviewId())) throw QuoteProblem.stale();
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_location_consents WHERE id=? AND owner_id=? AND location_id=? AND revision_id=? AND review_id=?)",Boolean.class,request.consentId(),actor,request.destinationId(),request.destinationRevisionId(),request.reviewId()))) throw QuoteProblem.stale();
        var rows=jdbc.queryForList("SELECT p.*,a.model_ref,a.solver_bound_ref,a.model_bound_ref,a.datum_bound_ref,a.solver_metres,a.model_metres,a.datum_metres,a.valid_from,a.model_valid_until,a.policy_valid_until FROM delivery_authority_scopes s JOIN delivery_policy_publications p ON p.id=s.active_publication_id AND p.scope_id=s.id AND p.scope_version=s.version JOIN delivery_quote_assurance a ON a.publication_id=p.id WHERE s.id=?",scope);
        if(rows.isEmpty()) throw QuoteProblem.unavailable();
        var p=rows.getFirst();
        if(!KarneyDistance.MODEL_ID.equals(p.get("model_id"))) throw QuoteProblem.unavailable();
        UUID publication=(UUID)p.get("id"),shopId=(UUID)p.get("location_id");
        var shop=authority.root(shopId,false);
        if(!shop.kind().equals("SHOP")||!shop.revision().equals(p.get("revision_id"))||!Objects.equals(shop.review(),p.get("review_id"))) throw QuoteProblem.unavailable();
        var shopReview=authority.usableReview(shop);var review=authority.usableReview(destination);
        if(!jdbc.queryForList("SELECT id FROM delivery_authority_revocations WHERE publication_id=?",publication).isEmpty()) throw QuoteProblem.unavailable();
        var e=jdbc.queryForMap("SELECT uncertainty_metres FROM delivery_location_reviews WHERE id=?",review.id());
        BigDecimal shopPin=jdbc.queryForObject("SELECT uncertainty_metres FROM delivery_location_reviews WHERE id=?",BigDecimal.class,shopReview.id());
        Instant from=instant(p.get("valid_from"));
        Instant cap=List.of(shopReview.validUntil(),review.validUntil(),instant(p.get("model_valid_until")),instant(p.get("policy_valid_until"))).stream().min(Instant::compareTo).orElseThrow();
        Instant current=now();if(current.isBefore(from)||!current.isBefore(cap)) throw new QuoteProblem(QuoteProblem.Code.EVIDENCE_NOT_READY);
        // Immutable authority refs and trust row bind all calculation inputs. No raw coordinates in token/receipt.
        String token=String.join("|",publication.toString(),p.get("scope_version").toString(),shop.revision().toString(),shopReview.id().toString(),
            destination.revision().toString(),review.id().toString(),request.consentId().toString(),Long.toString(destination.version()),p.get("model_ref").toString(),cap.toString());
        return new Source(scope,publication,((Number)p.get("scope_version")).longValue(),shopId,shop.revision(),shopReview.id(),destination.id(),destination.revision(),review.id(),request.consentId(),destination.version(),shopPin,
            (BigDecimal)e.get("uncertainty_metres"),(BigDecimal)p.get("solver_metres"),(BigDecimal)p.get("model_metres"),(BigDecimal)p.get("datum_metres"),from,cap,token);
    }
    /** Pure local calculation after the advisory RR transaction has ended. */
    public Calculation calculate(Source source, LocationPacket shop, LocationPacket destination) {
        if(!"WGS84".equals(shop.datum())||!"WGS84".equals(destination.datum())||!"COURIER_HANDOFF".equals(shop.reference())||!"DESTINATION_ENTRANCE".equals(destination.reference())) throw QuoteProblem.unavailable();
        var a=ExactCoordinate.parse(shop.latitude(),shop.longitude());var b=ExactCoordinate.parse(destination.latitude(),destination.longitude());
        var karney=new KarneyDistance();var centre=karney.metres(a,b);
        var uncertainty=new DistanceUncertainty(source.solver(),source.model(),source.datum(),karney.conversionBound(a),karney.conversionBound(b),source.shopPin(),source.destinationPin());
        var interval=uncertainty.around(centre);
        return new Calculation(source,centre,uncertainty,interval,vn.doancnpm.delivery.domain.DistanceFeePolicy.approvedDec05().assessInterval(interval.lower(),interval.upper()));
    }
    public LocationPacket packet(UUID revision) { return support.packet(revision); }
    public String keyMac(UUID actor, UUID scope, String key) { return protection.mac("quote-key:v1:"+actor+":CREATE_QUOTE_V1:"+scope,key); }
    public Optional<UUID> receipt(UUID actor, UUID scope, String key, QuoteRequest request) {
        var rows=jdbc.queryForList("SELECT * FROM delivery_quote_receipts WHERE actor_id=? AND operation='CREATE_QUOTE_V1' AND scope_id=? AND key_mac=?",actor,scope,keyMac(actor,scope,key));
        if(rows.isEmpty()) return Optional.empty();var row=rows.getFirst();
        if(!protection.mac("quote-request:v1",request.canonical()).equals(row.get("request_mac"))||
           !protection.mac("quote-collision:v1",request.canonical()).equals(row.get("body_mac"))) throw new QuoteProblem(QuoteProblem.Code.IDEMPOTENCY_CONFLICT);
        return Optional.of((UUID)(row.get("quote_id")==null?row.get("assessment_id"):row.get("quote_id")));
    }
    public void quota(UUID actor, UUID scope, int perMinute, int retained) {
        var count=jdbc.queryForMap("SELECT count(*) total,count(*) FILTER(WHERE completed_at>clock_timestamp()-INTERVAL '1 minute') recent FROM delivery_quote_receipts WHERE actor_id=? AND scope_id=?",actor,scope);
        if(((Number)count.get("total")).longValue()>=retained||((Number)count.get("recent")).longValue()>=perMinute) throw new QuoteProblem(QuoteProblem.Code.RATE_LIMITED);
    }
    public UUID insert(UUID actor, String key, QuoteRequest request, Calculation calculation, Instant created) {
        Source s=calculation.source();UUID id=UUID.randomUUID();var u=calculation.uncertainty();
        jdbc.update("INSERT INTO delivery_quote_contexts(id,owner_id,scope_id,publication_id,publication_version,shop_id,shop_revision_id,shop_review_id,destination_id,destination_revision_id,destination_review_id,consent_id,expected_destination_version,binding_mac,centre_metres,lower_metres,upper_metres,solver_metres,model_metres,datum_metres,shop_representation_metres,destination_representation_metres,shop_pin_metres,destination_pin_metres,created_at,validity_cap) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id,actor,s.scope(),s.publication(),s.publicationVersion(),s.shop(),s.shopRevision(),s.shopReview(),s.destination(),s.revision(),s.review(),s.consent(),request.expectedDestinationVersion(),protection.mac("quote-binding:v1",s.token()),calculation.centre(),calculation.interval().lower(),calculation.interval().upper(),u.solver(),u.model(),u.datum(),u.shopRepresentation(),u.destinationRepresentation(),u.shopPin(),u.destinationPin(),Timestamp.from(created),Timestamp.from(s.cap()));
        boolean quote=calculation.assessment().feeVnd().isPresent();
        if(quote) jdbc.update("INSERT INTO delivery_quotes(id,owner_id,scope_id,fee_vnd,expires_at) VALUES (?,?,?,?,?)",id,actor,s.scope(),calculation.assessment().feeVnd().getAsLong(),Timestamp.from(expiry(created,s.cap())));
        else jdbc.update("INSERT INTO delivery_quote_assessments(id,owner_id,scope_id,outcome) VALUES (?,?,?,?)",id,actor,s.scope(),calculation.assessment().outcome().name());
        jdbc.update("INSERT INTO delivery_quote_receipts(actor_id,operation,scope_id,key_mac,key_version,canonical_version,request_mac,body_mac,kind,quote_id,assessment_id) VALUES (?,'CREATE_QUOTE_V1',?,?,1,1,?,?,?, ?,?)",
            actor,s.scope(),keyMac(actor,s.scope(),key),protection.mac("quote-request:v1",request.canonical()),protection.mac("quote-collision:v1",request.canonical()),quote?"QUOTE":"ASSESSMENT",quote?id:null,quote?null:id);
        return id;
    }
    public static Instant expiry(Instant created, Instant cap) { return created.plusSeconds(300).isBefore(cap)?created.plusSeconds(300):cap; }
    public Effect effect(UUID actor, UUID id) {
        var rows=jdbc.queryForList("SELECT c.*,q.fee_vnd,q.expires_at,a.outcome FROM delivery_quote_contexts c LEFT JOIN delivery_quotes q ON q.id=c.id LEFT JOIN delivery_quote_assessments a ON a.id=c.id WHERE c.id=? AND c.owner_id=?",id,actor);
        if(rows.isEmpty()) throw QuoteProblem.missing();var c=rows.getFirst();
        if(c.get("fee_vnd")==null) return new Assessment(id,Outcome.valueOf((String)c.get("outcome")),instant(c.get("created_at")));
        return new Quote(id,(UUID)c.get("publication_id"),((Number)c.get("publication_version")).longValue(),(UUID)c.get("destination_id"),(UUID)c.get("destination_revision_id"),(UUID)c.get("destination_review_id"),(UUID)c.get("consent_id"),KarneyDistance.MODEL_ID,(BigDecimal)c.get("centre_metres"),(BigDecimal)c.get("lower_metres"),(BigDecimal)c.get("upper_metres"),((Number)c.get("fee_vnd")).longValue(),instant(c.get("created_at")),instant(c.get("expires_at")));
    }
    public Observation observe(Effect effect, Instant at) {
        if(effect instanceof Assessment) return new Observation(at,Usability.NOT_A_QUOTE,Set.of());
        Quote q=(Quote)effect;var reasons=EnumSet.noneOf(Usability.class);
        var c=jdbc.queryForMap("SELECT * FROM delivery_quote_contexts WHERE id=?",q.id());
        UUID model=jdbc.queryForObject("SELECT model_ref FROM delivery_quote_assurance WHERE publication_id=?",UUID.class,q.policyPublicationId());
        String originalToken=String.join("|",q.policyPublicationId().toString(),Long.toString(q.policyVersion()),c.get("shop_revision_id").toString(),c.get("shop_review_id").toString(),
            q.destinationRevisionId().toString(),q.reviewId().toString(),q.consentId().toString(),c.get("expected_destination_version").toString(),model.toString(),instant(c.get("validity_cap")).toString());
        if(!protection.mac("quote-binding:v1",originalToken).equals(c.get("binding_mac"))) throw QuoteProblem.unavailable();
        if(!at.isBefore(q.expiresAt())) reasons.add(Usability.EXPIRED);
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_authority_revocations WHERE publication_id=? OR review_id IN (?,?))",Boolean.class,q.policyPublicationId(),c.get("shop_review_id"),q.reviewId()))) reasons.add(Usability.REVOKED);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT count(*)=2 FROM delivery_location_payloads WHERE revision_id IN (?,?) AND redacted_at IS NULL",Boolean.class,c.get("shop_revision_id"),q.destinationRevisionId()))) reasons.add(Usability.REVOKED);
        var destination=authority.root(q.destinationId(),false);var shop=authority.root((UUID)c.get("shop_id"),false);
        var active=jdbc.queryForList("SELECT active_publication_id FROM delivery_authority_scopes WHERE id=?",UUID.class,c.get("scope_id"));
        if(active.isEmpty()||!q.policyPublicationId().equals(active.getFirst())||!q.destinationRevisionId().equals(destination.revision())||!q.reviewId().equals(destination.review())||!Objects.equals(c.get("shop_revision_id"),shop.revision())||!Objects.equals(c.get("shop_review_id"),shop.review())) reasons.add(Usability.STALE);
        Usability status=List.of(Usability.REVOKED,Usability.STALE,Usability.EXPIRED).stream().filter(reasons::contains).findFirst().orElse(Usability.CURRENT_AS_OF);
        return new Observation(at,status,reasons);
    }
    private static Instant instant(Object value) { return ((Timestamp)value).toInstant(); }
}
