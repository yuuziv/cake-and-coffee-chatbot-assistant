package vn.doancnpm.delivery.authority.infrastructure;

import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.delivery.authority.domain.*;

/** Persistence boundary. PII only in protected payload, never roots/history/receipts/audit. */
@Repository
public class AuthorityStore {
    public record Root(UUID id,UUID scope,String kind,UUID owner,UUID maker,UUID reviewer,long version,UUID revision,UUID review) {}
    public record Effect(UUID id,UUID locationId,long version) {}
    public record Review(UUID id,UUID revision,UUID reviewer,String outcome,Instant validUntil) {}
    private final JdbcTemplate jdbc;
    private final JsonMapper json=JsonMapper.builder().build();
    public AuthorityStore(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    public JdbcTemplate jdbc() {return jdbc;}
    public String json(Object object) {return json.writeValueAsString(object);}
    public <T> T decode(String text,Class<T> type) {return json.readValue(text,type);}
    public Instant now() {return jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();}
    public Root root(UUID id,boolean lock) {
        return jdbc.query("SELECT * FROM delivery_locations WHERE id=?"+(lock?" FOR UPDATE":""),(r,n)->new Root(r.getObject("id",UUID.class),r.getObject("scope_id",UUID.class),r.getString("kind"),r.getObject("owner_id",UUID.class),r.getObject("maker_id",UUID.class),r.getObject("assigned_reviewer_id",UUID.class),r.getLong("version"),r.getObject("current_revision_id",UUID.class),r.getObject("current_review_id",UUID.class)),id).stream().findFirst().orElseThrow(AuthorityProblem::missing);
    }
    public Set<UUID> participants(Root root) {
        var ids=new HashSet<>(List.of(root.maker(),root.reviewer())); if(root.owner()!=null) ids.add(root.owner()); return ids;
    }
    public void scope(UUID id) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_authority_scopes WHERE id=?)",Boolean.class,id))) throw AuthorityProblem.missing();
    }
    public long scopeVersion(UUID id,boolean lock) {
        var values=jdbc.queryForList("SELECT version FROM delivery_authority_scopes WHERE id=?"+(lock?" FOR UPDATE":""),Long.class,id);
        if(values.isEmpty()) throw AuthorityProblem.missing(); return values.getFirst();
    }
    public void touch(Root root,UUID revision,UUID review) {
        if(jdbc.update("UPDATE delivery_locations SET version=version+1,current_revision_id=?,current_review_id=? WHERE id=? AND version=?",revision,review,root.id(),root.version())!=1) throw AuthorityProblem.stale();
    }
    public void expected(Root root,long version) {if(version<0 || root.version()!=version) throw AuthorityProblem.stale();}
    public void requireGrant(UUID actor,UUID scope,AuthorityCapability capability) {
        Boolean allowed=jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_authority_grants g JOIN users u ON u.id=g.subject_id JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id AND r.code=g.required_role WHERE g.subject_id=? AND g.scope_id=? AND g.capability=? AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND g.revoked_at IS NULL AND g.valid_until>clock_timestamp())",Boolean.class,actor,scope,capability.name());
        if(!Boolean.TRUE.equals(allowed)) throw AuthorityProblem.denied();
    }
    public void requireCustomer(UUID actor) {
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM user_roles ur JOIN roles r ON r.id=ur.role_id WHERE ur.user_id=? AND r.code='CUSTOMER')",Boolean.class,actor))) throw AuthorityProblem.denied();
    }
    public void requireOwnerOrShopSubmit(UUID actor,Root root) {
        if(root.kind().equals("DESTINATION")) {if(!actor.equals(root.owner())) throw AuthorityProblem.missing(); requireCustomer(actor);}
        else requireGrant(actor,root.scope(),AuthorityCapability.SHOP_LOCATION_SUBMIT);
    }
    public Review usableReview(Root root) {
        if(root.review()==null) throw AuthorityProblem.unready();
        var reviews=jdbc.query("SELECT * FROM delivery_location_reviews e WHERE e.id=? AND e.revision_id=? AND e.outcome='ACCEPTED' AND e.valid_until>clock_timestamp() AND NOT EXISTS(SELECT 1 FROM delivery_authority_revocations x WHERE x.review_id=e.id)",(r,n)->new Review(r.getObject("id",UUID.class),r.getObject("revision_id",UUID.class),r.getObject("reviewer_id",UUID.class),r.getString("outcome"),r.getTimestamp("valid_until").toInstant()),root.review(),root.revision());
        if(reviews.isEmpty()) throw AuthorityProblem.unready();
        payload(root.revision()); return reviews.getFirst();
    }
    public record Payload(byte[] ciphertext,String policy) {
        public Payload {ciphertext=ciphertext.clone();}
        @Override public byte[] ciphertext() {return ciphertext.clone();}
        @Override public String toString(){return "ProtectedPayload[redacted]";}
    }
    public Payload payload(UUID revision) {
        var values=jdbc.query("SELECT ciphertext,policy_ref FROM delivery_location_payloads WHERE revision_id=? AND redacted_at IS NULL",(r,n)->new Payload(r.getBytes(1),r.getString(2)),revision);
        if(values.isEmpty()) throw AuthorityProblem.unready(); return values.getFirst();
    }
}
