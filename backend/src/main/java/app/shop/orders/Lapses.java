package app.shop.orders;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Once a minute, the orders whose 15 minutes are over lapse, and what they held can be bought again. */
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
}
