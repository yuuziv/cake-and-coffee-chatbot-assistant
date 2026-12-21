package vn.doancnpm.delivery.authority.application;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import vn.doancnpm.delivery.authority.domain.*;
import vn.doancnpm.delivery.authority.infrastructure.*;
import vn.doancnpm.delivery.authority.infrastructure.AuthorityStore.*;

/** Explicit one-way redaction with policy/legal-hold check; no retention job or production default. */
@Service
public class AuthorityPrivacy {
    private final AuthorityStore store;
    private final AuthoritySupport support;
    private final AuthorityTransactions transactions;
    public AuthorityPrivacy(AuthorityStore store,AuthoritySupport support,AuthorityTransactions transactions) {
        this.store=store;this.support=support;this.transactions=transactions;
    }
    public Effect redact(Authentication auth,UUID scope,String key,UUID location,UUID revision,long expected) {
        Root prepared=store.root(location,false);support.requireScoped(prepared,scope);
        return transactions.write(auth,scope,key,"REDACT",support.intent("REDACT",scope,"location",location,"revision",revision,"version",expected),store.participants(prepared),
            actor->store.requireGrant(actor,scope,AuthorityCapability.DELIVERY_PRIVACY_REDACT),actor->{
                Root root=support.lock(prepared,expected);
                if(!Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT EXISTS(SELECT 1 FROM delivery_location_revisions WHERE id=? AND location_id=?)",Boolean.class,revision,location))) throw AuthorityProblem.missing();
                var policy=support.policy(revision);
                if(!policy.redactionAllowed()||policy.legalHold()) throw AuthorityProblem.denied();
                if(revision.equals(root.revision())) support.revokeReview(root,actor,"PAYLOAD_REDACTED");
                if(store.jdbc().update("UPDATE delivery_location_payloads SET ciphertext=NULL,redacted_at=clock_timestamp(),redacted_by=? WHERE revision_id=? AND redacted_at IS NULL",actor,revision)!=1) throw AuthorityProblem.unready();
                store.touch(root,root.revision(),root.review());return new Effect(revision,location,root.version()+1);
            });
    }
}
