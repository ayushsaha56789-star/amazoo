package app.shop.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

/**
 * Which gateway the shop pays with, and that it does not start with the pretend one where it would take orders as
 * paid without money: next to Razorpay's keys, or on the live shop.
 */
class GatewaysTests {

    private static final PaymentSetup NONE = new PaymentSetup("", "", "", "https://api.razorpay.com");
    private static final PaymentSetup KEYS = new PaymentSetup("rzp_test_EXAMPLE000001", "not-a-real-secret", "",
            "https://api.razorpay.com");

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void razorpayWithItsKeysAndCashAloneWithout() {
        assertThat(Gateways.choose(KEYS, json, profiles(), false)).isInstanceOf(Razorpay.class);
        var none = Gateways.choose(NONE, json, profiles(), false);
        assertThat(none.on()).isFalse();
        assertThat(none.name()).isEqualTo("none");
    }

    @Test
    void pretendsOnALaptopAndTheTestWebsite() {
        assertThat(Gateways.choose(NONE, json, profiles("local"), true)).isInstanceOf(Pretend.class);
        assertThat(Gateways.choose(NONE, json, profiles("samples"), true)).isInstanceOf(Pretend.class);
    }

    @Test
    void neverPretendsNextToRazorpaysKeys() {
        assertThatThrownBy(() -> Gateways.choose(KEYS, json, profiles("local"), true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SHOP_PRETEND_PAYMENTS=false");
    }

    @Test
    void neverPretendsOnTheLiveShop() {
        // the live shop runs without profiles
        assertThatThrownBy(() -> Gateways.choose(NONE, json, profiles(), true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SHOP_PRETEND_PAYMENTS=false");
        assertThatThrownBy(() -> Gateways.choose(NONE, json, profiles("server"), true))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theKeysGoTogether() {
        assertThatThrownBy(() -> new PaymentSetup("rzp_test_EXAMPLE000001", "", "", "https://api.razorpay.com"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(KEYS.toString()).doesNotContain("EXAMPLE", "secret");
    }

    private static MockEnvironment profiles(String... active) {
        var environment = new MockEnvironment();
        environment.setActiveProfiles(active);
        return environment;
    }
}
