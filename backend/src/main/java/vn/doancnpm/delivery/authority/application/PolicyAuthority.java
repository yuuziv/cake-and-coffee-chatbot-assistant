package vn.doancnpm.delivery.authority.application;

import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.authority.infrastructure.*;
import vn.doancnpm.delivery.authority.infrastructure.AuthorityStore.*;
import static vn.doancnpm.delivery.authority.domain.AuthorityCapability.*;

/** Internal policy snapshot/revocation only. No quote, activation, grant minting or web surface. */
@Service
public class PolicyAuthority {
    private final AuthorityStore store;
    private final AuthoritySupport support;
    private final AuthorityTransactions transactions;
    public PolicyAuthority(AuthorityStore store,AuthoritySupport support,AuthorityTransactions transactions) {
        this.store=store;this.support=support;this.transactions=transactions;
    }
    public boolean operationallyActivated() {return false;}
    public Effect publish(Authentication auth,UUID scope,String key,UUID location,long expected,long scopeVersion) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        return transactions.write(auth,scope,key,"PUBLISH",support.intent("PUBLISH",scope,"location",location,"version",expected,"scopeVersion",scopeVersion),store.participants(prepared),
            actor->store.requireGrant(actor,scope,DELIVERY_POLICY_PUBLISH),actor->{
                Root root=support.lock(prepared,expected);
                if(!root.kind().equals("SHOP")||actor.equals(support.revisionMaker(root.revision()))) throw AuthorityProblem.denied();
                if(store.scopeVersion(scope,true)!=scopeVersion) throw AuthorityProblem.stale();
                var evidence=store.usableReview(root);support.packet(root.revision());var policy=support.policy(root.revision());
                UUID id=UUID.randomUUID();
                var tariff=vn.doancnpm.delivery.domain.DistanceFeePolicy.approvedDec05();
                store.jdbc().update("INSERT INTO delivery_policy_publications(id,scope_id,location_id,revision_id,review_id,publisher_id,scope_version,model_id,policy_ref,free_radius_metres,maximum_radius_metres,step_metres,fee_per_step_vnd) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",id,scope,location,root.revision(),evidence.id(),actor,scopeVersion+1,KarneyDistance.MODEL_ID,policy.reference(),tariff.freeRadiusMetres().longValueExact(),tariff.maximumRadiusMetres().longValueExact(),tariff.stepMetres().longValueExact(),tariff.feePerStartedStepVnd());
                if(store.jdbc().update("UPDATE delivery_authority_scopes SET active_publication_id=?,version=version+1 WHERE id=? AND version=?",id,scope,scopeVersion)!=1) throw AuthorityProblem.stale();
                store.touch(root,root.revision(),root.review());return new Effect(id,location,root.version()+1);
            });
    }
    public Effect revoke(Authentication auth,UUID scope,String key,UUID location,long expected,long scopeVersion) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        return transactions.write(auth,scope,key,"REVOKE_POLICY",support.intent("REVOKE_POLICY",scope,"location",location,"version",expected,"scopeVersion",scopeVersion),store.participants(prepared),
            actor->store.requireGrant(actor,scope,DELIVERY_POLICY_REVOKE),actor->{
                Root root=support.lock(prepared,expected);
                if(store.scopeVersion(scope,true)!=scopeVersion) throw AuthorityProblem.stale();
                var ids=store.jdbc().queryForList("SELECT active_publication_id FROM delivery_authority_scopes WHERE id=? AND active_publication_id IS NOT NULL",UUID.class,scope);
                if(ids.isEmpty()) throw AuthorityProblem.unready();UUID publication=ids.getFirst();
                if(!Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_policy_publications WHERE id=? AND location_id=?)",Boolean.class,publication,location))) throw AuthorityProblem.missing();
                store.jdbc().update("INSERT INTO delivery_authority_revocations(id,location_id,publication_id,actor_id,cause) VALUES (?,?,?,?,'POLICY_REVOKED')",UUID.randomUUID(),location,publication,actor);
                store.jdbc().update("UPDATE delivery_authority_scopes SET active_publication_id=NULL,version=version+1 WHERE id=?",scope);
                store.touch(root,root.revision(),root.review());return new Effect(publication,location,root.version()+1);
            });
    }
    public Effect revokeGrant(Authentication auth,UUID scope,String key,UUID grantId,UUID location,long expected) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        var subjects=store.jdbc().queryForList("SELECT subject_id FROM delivery_authority_grants WHERE id=? AND scope_id=?",UUID.class,grantId,scope);
        if(subjects.isEmpty()) throw AuthorityProblem.missing();
        var participants=store.participants(prepared);participants.add(subjects.getFirst());
        return transactions.write(auth,scope,key,"REVOKE_GRANT",support.intent("REVOKE_GRANT",scope,"grant",grantId,"location",location,"version",expected),participants,
            actor->store.requireGrant(actor,scope,DELIVERY_AUTHORITY_GRANT),actor->{
                Root root=support.lock(prepared,expected);
                store.jdbc().queryForList("SELECT id FROM delivery_authority_grants WHERE id=? ORDER BY id FOR UPDATE",UUID.class,grantId);
                if(store.jdbc().update("UPDATE delivery_authority_grants SET revoked_at=clock_timestamp() WHERE id=? AND scope_id=? AND revoked_at IS NULL",grantId,scope)!=1) throw AuthorityProblem.stale();
                store.touch(root,root.revision(),root.review());return new Effect(grantId,location,root.version()+1);
            });
    }
}
