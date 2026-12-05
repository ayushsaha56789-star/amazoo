package app.shop.staff;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Once an hour, what the log of staff keeps for longer than a year goes, as the privacy page says. The tests tidy when
 * they choose to (shop.tidy.cron=-).
 */
@Component
class LogTidy {

    private final ActivityLog log;

    LogTidy(ActivityLog log) {
        this.log = log;
    }

    @Scheduled(cron = "${shop.tidy.cron:0 7 * * * *}")
    void tidy() {
        log.tidy();
    }
}
