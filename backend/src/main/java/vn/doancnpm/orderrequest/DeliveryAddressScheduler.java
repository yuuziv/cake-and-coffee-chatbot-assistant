package vn.doancnpm.orderrequest;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** V56 queue scheduling belongs to the current runtime, never the isolated V11 harness. */
@Component
@Profile("!historical-test")
class DeliveryAddressScheduler {
    private final DeliveryAddressWorker worker;
    DeliveryAddressScheduler(DeliveryAddressWorker worker) { this.worker = worker; }
    @Scheduled(fixedDelay=3000)
    public void work() { worker.work(); }
}
