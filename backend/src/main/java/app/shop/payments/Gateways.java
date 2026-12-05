package app.shop.payments;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import tools.jackson.databind.json.JsonMapper;

/**
 * Which gateway shoppers pay with: Razorpay once its keys are set; the pretend one, when asked for, on a laptop or
 * with the sample shop; else none, and shoppers pay in cash at the door.
 */
@Configuration(proxyBeanMethods = false)
class Gateways {

    private static final Logger log = LoggerFactory.getLogger(Gateways.class);

    @Bean
    Gateway gateway(PaymentSetup setup, JsonMapper json, Environment environment,
            @Value("${shop.payments.pretend:false}") boolean pretend) {
        return choose(setup, json, environment, pretend);
    }

    /**
     * The gateway for these settings. The shop does not start when they do not go together: the pretend gateway with
     * Razorpay's keys, or anywhere but on a laptop or the test website, where it would take orders as paid without any
     * money.
     */
    static Gateway choose(PaymentSetup setup, JsonMapper json, Environment environment, boolean pretend) {
        if (pretend) {
            if (setup.set()) {
                throw new IllegalStateException("SHOP_PRETEND_PAYMENTS is on while Razorpay's keys are set. Set"
                        + " SHOP_PRETEND_PAYMENTS=false to use Razorpay, or take the keys away to pretend.");
            }
            if (!environment.acceptsProfiles(Profiles.of("local", "samples"))) {
                throw new IllegalStateException("SHOP_PRETEND_PAYMENTS is on, but this is neither a laptop nor the"
                        + " test website (the profiles local and samples): the live shop never takes an order as paid"
                        + " without money. Set SHOP_PRETEND_PAYMENTS=false.");
            }
            log.warn("Payments: the pretend gateway: shoppers \"pay\" on a page of this server, and no money moves");
            return new Pretend();
        }
        if (setup.set()) {
            log.info("Payments: Razorpay, with its {} keys", setup.keyId().strip().startsWith("rzp_live_") ? "live" : "test");
            if (setup.webhookSecret().isBlank()) {
                log.warn("Payments: no secret of Razorpay's webhook (SHOP_RAZORPAY_WEBHOOK_SECRET): the shop learns of"
                        + " a payment when it asks, within a minute, and not at once");
            }
            return new Razorpay(setup, json);
        }
        return new Gateway.Off();
    }
}
