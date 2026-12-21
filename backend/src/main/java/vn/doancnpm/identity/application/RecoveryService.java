package vn.doancnpm.identity.application;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import vn.doancnpm.identity.domain.*;
import vn.doancnpm.identity.security.LoginRateLimiter;
import java.util.Optional;

@Service
public class RecoveryService {
    private final IdentityMailGateway gateway;
    private final IdentityMailDispatcher dispatcher;
    private final IdentityTokenLifecycle tokens;
    private final LoginRateLimiter limiter;
    public RecoveryService(IdentityMailGateway gateway, IdentityMailDispatcher dispatcher, IdentityTokenLifecycle tokens, LoginRateLimiter limiter) {
        this.gateway = gateway; this.dispatcher = dispatcher; this.tokens = tokens; this.limiter = limiter;
    }
    public void register(String email, String password, String name, String address) {
        availableAndLimit("register", email, address);
        Optional<IdentityTokenLifecycle.Delivery> delivery;
        try { delivery = tokens.register(email, password, name); }
        catch (DataIntegrityViolationException duplicateRace) {
            if (!tokens.registered(email)) throw duplicateRace;
            delivery = Optional.empty();
        }
        dispatcher.enqueue(delivery);
    }
    public void request(String email, TokenPurpose purpose, String address) {
        availableAndLimit(purpose.name(), email, address);
        dispatcher.enqueueAfterCommit(tokens.request(email, purpose));
    }
    public void confirm(String token, TokenPurpose purpose, String password, String address) {
        if (!limiter.acquire(purpose + "_CONFIRM", LoginRateLimiter.key(token), address)) throw new IdentityProblem(IdentityProblem.Code.RATE_LIMITED);
        tokens.confirm(token, purpose, password);
    }
    private void availableAndLimit(String operation, String email, String address) {
        // Delivery availability is checked before account lookup, uniformly for known and unknown identifiers.
        if (!gateway.available()) throw new IdentityProblem(IdentityProblem.Code.DELIVERY_UNAVAILABLE);
        if (!limiter.acquire(operation, email, address)) throw new IdentityProblem(IdentityProblem.Code.RATE_LIMITED);
    }
}
