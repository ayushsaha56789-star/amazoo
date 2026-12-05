package app.shop.payments;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The payment gateway the owner signed up with: Razorpay, with the two keys of its dashboard (Account and settings, API
 * keys) and the secret of its webhook. Only ever set on the server (SHOP_RAZORPAY_KEY_ID and the others), never in the
 * admin. Without keys, shoppers pay in cash at the door, as before. See docs/online-payment.md.
 *
 * @param keyId         the key id, rzp_test_... while trying it out, rzp_live_... for real money
 * @param keySecret     its secret
 * @param webhookSecret the secret written at the webhook in the dashboard, which signs what Razorpay tells the shop by
 *                      itself; without it, the shop learns of a payment only when it asks, once a minute
 * @param api           where Razorpay's web API is; another only in the tests
 */
@ConfigurationProperties("shop.razorpay")
record PaymentSetup(@DefaultValue("") String keyId, @DefaultValue("") String keySecret,
        @DefaultValue("") String webhookSecret, @DefaultValue("https://api.razorpay.com") String api) {

    PaymentSetup {
        if (keyId.isBlank() != keySecret.isBlank()) {
            throw new IllegalArgumentException("SHOP_RAZORPAY_KEY_ID and SHOP_RAZORPAY_KEY_SECRET go together: both or"
                    + " neither.");
        }
    }

    /** Whether Razorpay is set up at all. */
    boolean set() {
        return !keyId.isBlank();
    }

    /** Nothing of the keys. */
    @Override
    public String toString() {
        return set() ? "PaymentSetup[set]" : "PaymentSetup[not set]";
    }
}
