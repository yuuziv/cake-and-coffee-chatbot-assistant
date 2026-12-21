package vn.doancnpm.identity.application;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import java.util.Optional;
import java.util.concurrent.*;

/** Bounded single-node dispatch: transport latency must not reveal account existence to the HTTP caller. */
@Component
public class IdentityMailDispatcher {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(IdentityMailDispatcher.class);
    private final IdentityMailGateway gateway;
    private final IdentityTokenLifecycle tokens;
    private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(100), Thread.ofPlatform().daemon().name("identity-mail-", 0).factory(), new ThreadPoolExecutor.AbortPolicy());
    public IdentityMailDispatcher(IdentityMailGateway gateway, IdentityTokenLifecycle tokens) { this.gateway = gateway; this.tokens = tokens; }
    public void enqueue(Optional<IdentityTokenLifecycle.Delivery> delivery) {
        try {
            // Unknown/ineligible accounts enqueue a no-op too, avoiding an account-dependent queue-full response.
            executor.execute(() -> delivery.ifPresent(message -> {
                try { gateway.send(message.recipient(), message.purpose(), message.token()); }
                catch (RuntimeException unavailable) {
                    try { tokens.deliveryFailed(message.tokenId()); }
                    catch (RuntimeException persistenceFailure) { LOG.error("Identity mail failure could not be recorded"); }
                }
            }));
        } catch (RejectedExecutionException full) {
            delivery.ifPresent(message -> tokens.deliveryFailed(message.tokenId()));
            throw new IdentityProblem(IdentityProblem.Code.DELIVERY_UNAVAILABLE);
        }
    }
    public void enqueueAfterCommit(Optional<IdentityTokenLifecycle.Delivery> delivery) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) { enqueue(delivery); return; }
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
            @Override public void afterCommit() {
                try { enqueue(delivery); }
                catch (vn.doancnpm.identity.application.IdentityProblem unavailable) {
                    // enqueue retires the token on queue failure; the accepted request is not a delivery promise.
                }
            }
        });
    }
    @PreDestroy public void stop() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS)) executor.shutdownNow();
    }
}
