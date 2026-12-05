package app.shop.orders;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Once a minute, the orders whose 15 minutes are over lapse, and what they held can be bought again. Once an hour, those
 * that lapsed without ever being confirmed go 30 days after they were placed, as the privacy page says. The tests tidy
 * when they choose to (shop.tidy.cron=-).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class Lapses {

    private final Orders orders;

    Lapses(Orders orders) {
        this.orders = orders;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    void lapse() {
        orders.lapse();
    }

    @Scheduled(cron = "${shop.tidy.cron:0 7 * * * *}")
    void tidy() {
        orders.tidy();
    }
}
