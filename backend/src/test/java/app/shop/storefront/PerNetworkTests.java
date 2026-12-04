package app.shop.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.catalogue.Catalogue;
import app.shop.customer.Networks;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * What one network may start in an hour: new guests, and searches that found nothing for the owner to look at. The
 * requests come from addresses of their own, as the server in front of the shop says them.
 */
@ShopTest
class PerNetworkTests {

    @Autowired
    Networks networks;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    Catalogue catalogue;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    /** A clock whose hands the test moves. */
    static final class Hands extends Clock {

        Instant now = Instant.parse("2026-12-04T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void oneNetworkTheNetworksAroundItAndAllAreCountedEachHour() {
        var hands = new Hands();
        var limit = new PerNetwork(networks, hands, 2, 3, 5);
        // one network gets two
        assertThat(limit.tooMany("198.18.40.1")).isFalse();
        assertThat(limit.tooMany("198.18.40.1")).isFalse();
        assertThat(limit.tooMany("198.18.40.1")).isTrue();
        // the networks around it three together
        assertThat(limit.tooMany("198.18.40.2")).isFalse();
        assertThat(limit.tooMany("198.18.40.3")).isTrue();
        // and all of them five
        assertThat(limit.tooMany("198.18.41.1")).isFalse();
        assertThat(limit.tooMany("198.18.42.1")).isFalse();
        assertThat(limit.tooMany("198.18.43.1")).isTrue();
        // the laptop that runs the shop is not counted
        assertThat(limit.tooMany("127.0.0.1")).isFalse();
        // a new hour starts from nothing
        hands.now = hands.now.plusSeconds(3600);
        assertThat(limit.tooMany("198.18.40.1")).isFalse();
        assertThat(limit.tooMany("198.18.43.1")).isFalse();
    }

    @Test
    @Transactional
    void aNetworkStartsSixtyNewCartsAnHourAndAGuestWhoHasOneGoesOn() {
        long mug = catalogue.live("chai-mug-320-ml").orElseThrow().activeVariants().getFirst().id();
        stock.set(mug, 100);
        long hour = hour();
        // a guest who started a cart elsewhere
        var guest = put("198.18.31.1", null, mug).getResponse().getCookie("guest");
        assertThat(guest).isNotNull();
        for (int i = 0; i < Shoppers.NEW_FROM_ONE_PLACE; i++) {
            assertThat(put("198.18.30.1", null, mug)).hasStatusOk();
        }
        var refused = put("198.18.30.1", null, mug);
        // a browser can make up a guest, but not the cart the shop keeps for one
        var madeUp = put("198.18.30.1", new Cookie("guest", UUID.randomUUID().toString()), mug);
        assumeThat(hour()).as("the hour did not change during the test").isEqualTo(hour);
        assertThat(refused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(json.readTree(refused.getResponse().getContentAsByteArray()).get("detail").asString())
                .isEqualTo(Shoppers.MANY_NEW);
        assertThat(madeUp).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        // the guest whose cart the shop keeps goes on there, and the network next door starts its own
        assertThat(put("198.18.30.1", guest, mug)).hasStatusOk();
        assertThat(put("198.18.30.2", null, mug)).hasStatusOk();
    }

    @Test
    @Transactional
    void aNetworkHasTwentySearchesThatFoundNothingLookedAtInAnHour() {
        long hour = hour();
        for (int i = 0; i <= StorefrontController.MISSED_FROM_ONE_PLACE; i++) {
            var words = "qwzx " + String.valueOf((char) ('a' + i)).repeat(3);
            assertThat(missed("198.18.32.1", words)).hasStatus(HttpStatus.NO_CONTENT);
        }
        int kept = jdbc.sql("select count(*) from search_log where words like 'qwzx %'").query(Integer.class).single();
        assumeThat(hour()).as("the hour did not change during the test").isEqualTo(hour);
        assertThat(kept).isEqualTo(StorefrontController.MISSED_FROM_ONE_PLACE);
    }

    private MvcTestResult put(String address, @Nullable Cookie guest, long variant) {
        var request = mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("quantity", 1, "key", UUID.randomUUID())));
        if (guest != null) {
            request = request.cookie(guest);
        }
        return request.with(r -> {
            r.setRemoteAddr(address);
            return r;
        }).exchange();
    }

    private MvcTestResult missed(String address, String words) {
        return mvc.post().uri("/api/shop/missed").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("q", words))).with(r -> {
                    r.setRemoteAddr(address);
                    return r;
                }).exchange();
    }

    private static long hour() {
        return Instant.now().getEpochSecond() / 3600;
    }
}
