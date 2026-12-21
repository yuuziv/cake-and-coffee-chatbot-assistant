package vn.doancnpm.delivery.authority.infrastructure;

import java.util.*;
import vn.doancnpm.delivery.authority.application.*;
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.authority.infrastructure.AuthorityStore.Root;
import org.springframework.stereotype.Component;

@Component
public class AuthoritySupport {
    private final AuthorityStore store;
    private final AuthorityProtection protection;
    private final AuthorityPolicies policies;
    public AuthoritySupport(AuthorityStore store,AuthorityProtection protection,AuthorityPolicies policies) {
        this.store=store;this.protection=protection;this.policies=policies;
    }
    public String intent(String operation,UUID scope,Object... pairs) {
        var values=new TreeMap<String,Object>();values.put("canonicalVersion",1);values.put("operation",operation);values.put("scope",scope);
        for(int n=0;n<pairs.length;n+=2) values.put((String)pairs[n],pairs[n+1]);
        return store.json(values);
    }
    /** Root namespace order: scope -> location; O is already exclusive. */
    public Root lock(Root prepared,long expected) {
        if(expected<0) throw AuthorityProblem.invalid();
        store.scopeVersion(prepared.scope(),true); Root root=store.root(prepared.id(),true);
        if(!root.revision().equals(prepared.revision())||!root.reviewer().equals(prepared.reviewer())) throw AuthorityProblem.stale();
        store.expected(root,expected);return root;
    }
    public void requireScoped(Root root,UUID scope) {if(!root.scope().equals(scope)) throw AuthorityProblem.missing();}
    public void revision(Root root,UUID revision) {if(revision==null||!root.revision().equals(revision)) throw AuthorityProblem.stale();}
    public UUID revisionMaker(UUID revision) {return store.jdbc().queryForObject("SELECT created_by FROM delivery_location_revisions WHERE id=?",UUID.class,revision);}
    public LocationPacket packet(UUID revision) {
        var payload=store.payload(revision);
        String raw=protection.open("location:"+revision,payload.ciphertext());
        String mac=store.jdbc().queryForObject("SELECT content_mac FROM delivery_location_revisions WHERE id=?",String.class,revision);
        if(!protection.mac("content",raw).equals(mac)) throw AuthorityProblem.unready();
        return store.decode(raw,LocationPacket.class);
    }
    public void insertRevision(UUID location,UUID revision,UUID actor,LocationPacket packet,String policyRef) {
        policies.require(policyRef);
        if(packet==null||packet.capturedAt().isAfter(store.now())) throw AuthorityProblem.invalid();
        String raw=store.json(packet);
        store.jdbc().update("INSERT INTO delivery_location_revisions(id,location_id,content_mac,created_by) VALUES (?,?,?,?)",revision,location,protection.mac("content",raw),actor);
        store.jdbc().update("INSERT INTO delivery_location_payloads(revision_id,ciphertext,policy_ref) VALUES (?,?,?)",revision,protection.seal("location:"+revision,raw),policyRef);
    }
    public AuthorityPolicies.Policy policy(UUID revision) {return policies.require(store.payload(revision).policy());}
    public void revokeReview(Root root,UUID actor,String cause) {
        if(root.review()!=null) store.jdbc().update("INSERT INTO delivery_authority_revocations(id,location_id,review_id,actor_id,cause) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",UUID.randomUUID(),root.id(),root.review(),actor,cause);
        var publications=store.jdbc().queryForList("SELECT p.id FROM delivery_policy_publications p JOIN delivery_authority_scopes s ON s.active_publication_id=p.id WHERE s.id=? AND p.location_id=?",UUID.class,root.scope(),root.id());
        for(UUID id:publications) {
            store.jdbc().update("INSERT INTO delivery_authority_revocations(id,location_id,publication_id,actor_id,cause) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",UUID.randomUUID(),root.id(),id,actor,cause.equals("PAYLOAD_REDACTED")?cause:"POLICY_REVOKED");
            store.jdbc().update("UPDATE delivery_authority_scopes SET active_publication_id=NULL,version=version+1 WHERE id=? AND active_publication_id=?",root.scope(),id);
        }
    }
}
