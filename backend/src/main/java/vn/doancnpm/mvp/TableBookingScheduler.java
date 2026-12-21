package vn.doancnpm.mvp;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Current-schema reservation expiry must never enter the isolated historical runtime. */
@Component
@Profile("!historical-test")
class TableBookingScheduler {
    private final TableBookingService service;
    TableBookingScheduler(TableBookingService service) { this.service = service; }
    @Scheduled(fixedDelay=60000,initialDelay=60000)
    public void expirePending() { service.expirePending(); }
}
