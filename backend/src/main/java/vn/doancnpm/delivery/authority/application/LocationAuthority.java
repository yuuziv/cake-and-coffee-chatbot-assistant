package vn.doancnpm.delivery.authority.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.authority.infrastructure.*;
import vn.doancnpm.delivery.authority.infrastructure.AuthorityStore.*;
import vn.doancnpm.identity.application.*;
import static vn.doancnpm.delivery.authority.domain.AuthorityCapability.*;

/** Immutable location R -> staff E -> owner's final C. Internal only, no web caller/bootstrap. */
@Service
public class LocationAuthority {
    private final AuthorityStore store;
    private final AuthoritySupport support;
    private final AuthorityTransactions transactions;
    private final IdentityWriteFence identities;
    private final AuditWriter audit;
    private final TransactionTemplate read;
    public LocationAuthority(AuthorityStore store,AuthoritySupport support,AuthorityTransactions transactions,
                             IdentityWriteFence identities,AuditWriter audit,PlatformTransactionManager manager) {
        this.store=store;this.support=support;this.transactions=transactions;this.identities=identities;this.audit=audit;
        read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    public Effect createShop(Authentication auth,UUID scope,String key,UUID reviewer,LocationPacket packet,String policy) {
        return create(auth,scope,key,reviewer,packet,policy,"SHOP");
    }
    public Effect createDestination(Authentication auth,UUID scope,String key,UUID reviewer,LocationPacket packet,String policy) {
        return create(auth,scope,key,reviewer,packet,policy,"DESTINATION");
    }
    private Effect create(Authentication auth,UUID scope,String key,UUID reviewer,LocationPacket packet,String policy,String kind) {
        if(reviewer==null||packet==null||!packet.reference().equals(kind.equals("SHOP")?"COURIER_HANDOFF":"DESTINATION_ENTRANCE")) throw AuthorityProblem.invalid();
        String op="CREATE_"+kind;
        return transactions.write(auth,scope,key,op,support.intent(op,scope,"reviewer",reviewer,"packet",packet,"policy",policy),Set.of(reviewer),
            actor->{if(kind.equals("SHOP")) store.requireGrant(actor,scope,SHOP_LOCATION_SUBMIT);else store.requireCustomer(actor);},
            actor->{
                if(actor.equals(reviewer)) throw AuthorityProblem.denied();
                store.requireGrant(reviewer,scope,kind.equals("SHOP")?SHOP_LOCATION_REVIEW:DESTINATION_LOCATION_REVIEW);
                store.scopeVersion(scope,true);
                UUID id=UUID.randomUUID(),revision=UUID.randomUUID();
                store.jdbc().update("INSERT INTO delivery_locations(id,scope_id,kind,owner_id,maker_id,assigned_reviewer_id,current_revision_id) VALUES (?,?,?,?,?,?,?)",id,scope,kind,kind.equals("SHOP")?null:actor,actor,reviewer,revision);
                support.insertRevision(id,revision,actor,packet,policy);
                return new Effect(revision,id,0);
            });
    }
    public Effect revise(Authentication auth,UUID scope,String key,UUID location,long expected,LocationPacket packet,String policy) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        if(packet==null||!packet.reference().equals(prepared.kind().equals("SHOP")?"COURIER_HANDOFF":"DESTINATION_ENTRANCE")) throw AuthorityProblem.invalid();
        return transactions.write(auth,scope,key,"REVISE",support.intent("REVISE",scope,"location",location,"version",expected,"packet",packet,"policy",policy),store.participants(prepared),
            actor->store.requireOwnerOrShopSubmit(actor,prepared),actor->{
                Root root=support.lock(prepared,expected);
                if(actor.equals(root.reviewer())) throw AuthorityProblem.denied();
                UUID revision=UUID.randomUUID();support.insertRevision(root.id(),revision,actor,packet,policy);
                support.revokeReview(root,actor,"REVIEW_REVOKED");
                store.touch(root,revision,null);return new Effect(revision,root.id(),root.version()+1);
            });
    }
    public enum Outcome { ACCEPTED, NEEDS_EVIDENCE, REJECTED }
    public record Assurance(Outcome outcome,UUID sourceEvidence,BigDecimal uncertaintyMetres,Instant validUntil) {
        public Assurance {
            if(outcome==null||sourceEvidence==null) throw AuthorityProblem.invalid();
            if(outcome==Outcome.ACCEPTED) {
                if(uncertaintyMetres==null||uncertaintyMetres.signum()<0||uncertaintyMetres.scale()>9||(long)uncertaintyMetres.precision()-uncertaintyMetres.scale()>9||validUntil==null) throw AuthorityProblem.invalid();
                uncertaintyMetres=uncertaintyMetres.stripTrailingZeros();
            } else if(uncertaintyMetres!=null||validUntil!=null) throw AuthorityProblem.invalid();
        }
    }
    public Effect review(Authentication auth,UUID scope,String key,UUID location,UUID revision,long expected,Assurance evidence) {
        if(evidence==null) throw AuthorityProblem.invalid();
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        return transactions.write(auth,scope,key,"REVIEW",support.intent("REVIEW",scope,"location",location,"revision",revision,"version",expected,"evidence",evidence),store.participants(prepared),
            actor->requireReviewer(actor,prepared),actor->{
                Root root=support.lock(prepared,expected);support.revision(root,revision);
                if(actor.equals(support.revisionMaker(revision))||actor.equals(root.owner())) throw AuthorityProblem.denied();
                if(root.owner()!=null&&!Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE')",Boolean.class,root.owner()))) throw AuthorityProblem.unready();
                support.packet(revision);var policy=support.policy(revision);Instant now=store.now();
                if(evidence.outcome()==Outcome.ACCEPTED && (!evidence.validUntil().isAfter(now)||evidence.validUntil().isAfter(now.plus(policy.maximumEvidenceValidity())))) throw AuthorityProblem.unready();
                UUID id=UUID.randomUUID();
                // A later review replaces current conjunction but never rewrites earlier E/C history.
                support.revokeReview(root,actor,"REVIEW_REVOKED");
                store.jdbc().update("INSERT INTO delivery_location_reviews(id,location_id,revision_id,reviewer_id,outcome,source_evidence_ref,process_ref,uncertainty_metres,valid_until) VALUES (?,?,?,?,?,?,?,?,?)",id,location,revision,actor,evidence.outcome().name(),evidence.sourceEvidence(),policy.reference(),evidence.uncertaintyMetres(),evidence.validUntil()==null?null:java.sql.Timestamp.from(evidence.validUntil()));
                store.touch(root,revision,id);return new Effect(id,location,root.version()+1);
            });
    }
    public Effect consent(Authentication auth,UUID scope,String key,UUID location,UUID revision,UUID review,long expected) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        return transactions.write(auth,scope,key,"CONSENT",support.intent("CONSENT",scope,"location",location,"revision",revision,"review",review,"version",expected),store.participants(prepared),
            actor->{if(!"DESTINATION".equals(prepared.kind())||!actor.equals(prepared.owner())) throw AuthorityProblem.missing();store.requireCustomer(actor);},actor->{
                Root root=support.lock(prepared,expected);support.revision(root,revision);
                var evidence=store.usableReview(root);
                if(!evidence.id().equals(review)) throw AuthorityProblem.stale();
                UUID id=UUID.randomUUID();
                store.jdbc().update("INSERT INTO delivery_location_consents(id,location_id,revision_id,review_id,owner_id) VALUES (?,?,?,?,?)",id,location,revision,review,actor);
                store.touch(root,revision,review);return new Effect(id,location,root.version()+1);
            });
    }
    public Effect revokeReview(Authentication auth,UUID scope,String key,UUID location,long expected) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        return transactions.write(auth,scope,key,"REVOKE_REVIEW",support.intent("REVOKE_REVIEW",scope,"location",location,"version",expected),store.participants(prepared),
            actor->requireReviewer(actor,prepared),actor->{
                Root root=support.lock(prepared,expected);if(root.review()==null) throw AuthorityProblem.unready();
                support.revokeReview(root,actor,"REVIEW_REVOKED");store.touch(root,root.revision(),root.review());return new Effect(root.review(),location,root.version()+1);
            });
    }
    private void requireReviewer(UUID actor,Root root) {
        if(!actor.equals(root.reviewer())||actor.equals(root.owner())) throw AuthorityProblem.denied();
        store.requireGrant(actor,root.scope(),root.kind().equals("SHOP")?SHOP_LOCATION_REVIEW:DESTINATION_LOCATION_REVIEW);
    }
    public LocationPacket readPayload(Authentication auth,UUID location) {
        return read.execute(tx->{
            identities.requireCurrent(auth);UUID actor=identities.actor(auth);Root root=store.root(location,false);
            if(!actor.equals(root.owner())) {
                if(!actor.equals(root.reviewer())) throw AuthorityProblem.missing();
                store.requireGrant(actor,root.scope(),DELIVERY_EVIDENCE_READ);
            }
            var packet=support.packet(root.revision());audit.security(actor,"AUTHORITY_PAYLOAD_READ","SUCCESS");return packet;
        });
    }
    public Optional<UUID> currentConsent(Authentication auth,UUID location) {
        return read.execute(tx->{
            identities.requireCurrent(auth);var root=store.root(location,false);
            if(!identities.actor(auth).equals(root.owner())) throw AuthorityProblem.missing();
            try {store.usableReview(root);} catch(AuthorityProblem unavailable) {if(unavailable.code()==AuthorityProblem.Code.EVIDENCE_NOT_READY) return Optional.empty();throw unavailable;}
            return store.jdbc().queryForList("SELECT id FROM delivery_location_consents WHERE location_id=? AND revision_id=? AND review_id=? AND owner_id=?",UUID.class,root.id(),root.revision(),root.review(),root.owner()).stream().findFirst();
        });
    }
}
