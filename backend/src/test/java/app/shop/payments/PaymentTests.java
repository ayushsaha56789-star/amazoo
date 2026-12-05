package app.shop.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.stock.Stock;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Paying orders online, with the pretend gateway, as on a laptop: the money confirms the order that waits; money that
 * comes too late, or a second time, goes back by itself; no more goes back than came; and nothing is lost while the
 * gateway cannot be reached. Every test uses numbers of its own and puts back the stock it changed.
 */
@ShopTest
class PaymentTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "Near the post office, MG Road", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    @Autowired
    Orders orders;

    @Autowired
    Payments payments;

    @Autowired
    Gateway gateway;

    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void moneyOnlineConfirmsTheOrderThatWaits() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            long number = place(mug, 2);
            var back = back(number);
            assertThat(payments.on()).isTrue();
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.NOT_PAID);

            var asked = Instant.now();
            var started = payments.start(number, back);
            assertThat(started.url().toString())
                    .startsWith("http://localhost:4200/api/shop/payments/pretend/plink_pretend");
            assertThat(started.until()).isBetween(asked.plus(Payments.PAY_WITHIN).minusSeconds(30),
                    Instant.now().plus(Payments.PAY_WITHIN).plusSeconds(5));
            // a second tap on "Pay": the same link
            assertThat(payments.start(number, back)).isEqualTo(started);
            var paying = payments.standing(number);
            assertThat(paying.standing()).isEqualTo(Payments.Standing.PAYING);
            assertThat(paying.url()).isEqualTo(started.url());
            assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.WAITING);

            // the gateway's page, through the whole shop and its safety rules
            var path = started.url().getPath();
            var page = mvc.get().uri(path).exchange();
            assertThat(page).hasStatusOk();
            assertThat(page.getResponse().getHeader("Content-Security-Policy")).isEqualTo(PaymentsSecurity.POLICY);
            assertThat(page.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(text(page)).contains("Pretend payment", "Order " + Orders.shown(number));
            var paid = mvc.post().uri(path).param("do", "pay").exchange();
            assertThat(paid).hasStatusOk();
            assertThat(text(paid)).contains("No money moved");

            // the shopper's page asks again a few seconds later
            later(number);
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.PAID);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            // sold: the two stay off the shelf
            assertThat(left(mug)).isEqualTo(before - 2);
            assertThat(payment(order.id())).isEqualTo("online paid");
            assertThat(jdbc.sql("select amount from pay_in where order_id = :order and kept")
                    .param("order", order.id()).query(BigDecimal.class).single()).isEqualByComparingTo(order.total());
            // once paid, the shop no longer asks about it, and nothing goes back
            assertThat(jdbc.sql("select status || ' ' || coalesce(ask_at::text, 'never') from pay_link where order_id = :order")
                    .param("order", order.id()).query(String.class).single()).isEqualTo("paid never");
            assertThat(refunds(order.id())).isEmpty();
            refused(() -> payments.start(number, back), Payments.PAID);
        });
    }

    @Test
    void moneyForAnOrderThatEndedGoesBackByItself() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            long number = place(mug, 1);
            var link = link(payments.start(number, back(number)));
            // its 15 minutes end while the shopper is still on the gateway's page
            jdbc.sql("update orders set until = now() - interval '1 second' where number = :n")
                    .param("n", number).update();
            orders.lapse();
            assertThat(left(mug)).isEqualTo(before);
            refused(() -> payments.start(number, back(number)), Payments.NOT_WAITING);
            assertThat(pretend().pay(link)).isTrue();

            assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.GOING_BACK);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.LAPSED);
            assertThat(left(mug)).isEqualTo(before);
            assertThat(payment(order.id())).isEqualTo("cash void");
            assertThat(refunds(order.id())).containsExactly("pending");

            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent");
            var refund = jdbc.sql("select * from refund where order_id = :order").param("order", order.id())
                    .query().singleRow();
            assertThat((BigDecimal) refund.get("amount")).isEqualByComparingTo(order.total());
            assertThat(refund.get("method")).isEqualTo("source");
            assertThat(refund.get("sent_to")).isEqualTo("upi");
            assertThat((String) refund.get("reference")).matches("R[A-Z2-9]{15}");
            assertThat((String) refund.get("gateway_refund")).startsWith("rfnd_pretend");
            assertThat(refund.get("sent_at")).isNotNull();
            assertThat(refund.get("trouble")).isNull();
            // the next sweep sends nothing more
            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent");
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.GOING_BACK);
        });
    }

    @Test
    void anOrderIsPaidOnceAndMoneyOnALinkThatWasCancelledGoesBack() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 1);
            var back = back(number);
            var first = link(payments.start(number, back));
            // under two minutes left on the first link: a tap on "Pay" cancels it, and makes a new one
            jdbc.sql("update pay_link set expires_at = now() + interval '1 minute' where link = :link")
                    .param("link", first).update();
            var second = link(payments.start(number, back));
            assertThat(second).isNotEqualTo(first);
            assertThat(status(first)).isEqualTo("cancelled");
            assertThat(pretend().pay(first)).isFalse();
            // the shopper was paying on the first link's page at that very moment: its money comes all the same
            assertThat(pretend().payAnyway(first)).isTrue();
            assertThat(pretend().pay(second)).isTrue();

            assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.PAID);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            assertThat(refunds(order.id())).isEmpty();

            // the gateway says by itself that the first link was paid: the next sweep asks, and sends that money back
            var event = "evt_" + UUID.randomUUID().toString().replace("-", "");
            payments.heard(event, "payment_link.paid", first);
            payments.sweep(soon());
            assertThat(status(first)).isEqualTo("paid");
            assertThat(jdbc.sql("select kept from pay_in where order_id = :order order by id")
                    .param("order", order.id()).query(Boolean.class).list()).containsExactlyInAnyOrder(true, false);
            assertThat(refunds(order.id())).containsExactly("sent");
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.PAID);
            assertThat(payment(order.id())).isEqualTo("online paid");

            // the same message again is taken once: the link is not asked about again
            payments.heard(event, "payment_link.paid", first);
            assertThat(jdbc.sql("select ask_at is null from pay_link where link = :link").param("link", first)
                    .query(Boolean.class).single()).isTrue();
            assertThat(jdbc.sql("select count(*) from pay_event where id = :event").param("event", event)
                    .query(Integer.class).single()).isOne();
        });
    }

    @Test
    void noMoreGoesBackThanCameAndOnlyWhatWasPaidOnline() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 2);
            payOnline(number);
            var order = orders.withNumber(number).orElseThrow();
            var total = order.total();
            var some = new BigDecimal("100.00");
            var rest = total.subtract(some);

            payments.giveBack(number, some, null, null);
            refused(() -> payments.giveBack(number, rest.add(new BigDecimal("0.01")), null, null), Payments.TOO_MUCH);
            payments.giveBack(number, rest, null, null);
            refused(() -> payments.giveBack(number, new BigDecimal("0.01"), null, null), Payments.TOO_MUCH);
            assertThatThrownBy(() -> payments.giveBack(number, BigDecimal.ZERO, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> payments.giveBack(number, new BigDecimal("1.005"), null, null))
                    .isInstanceOf(IllegalArgumentException.class);

            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent", "sent");
            assertThat(jdbc.sql("select sum(amount) from refund where order_id = :order").param("order", order.id())
                    .query(BigDecimal.class).single()).isEqualByComparingTo(total);
            assertThat(jdbc.sql("select count(distinct gateway_refund) from refund where order_id = :order")
                    .param("order", order.id()).query(Integer.class).single()).isEqualTo(2);

            // an order to pay at the door: nothing of it goes back through the gateway
            long cash = place(mug, 1);
            refused(() -> payments.giveBack(cash, new BigDecimal("10.00"), null, null), Payments.NOT_ONLINE);
            assertThatThrownBy(() -> payments.giveBack(1, new BigDecimal("10.00"), null, null))
                    .isInstanceOf(NotFound.class);
        });
    }

    @Test
    void nothingIsLostWhileTheGatewayCannotBeReached() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 1);
            var back = back(number);
            var order = orders.withNumber(number).orElseThrow();
            try {
                pretend().down(true);
                refused(() -> payments.start(number, back), Payments.NOT_NOW);
                assertThat(statuses(order.id())).containsExactly("failed");

                pretend().down(false);
                var link = link(payments.start(number, back));
                assertThat(statuses(order.id())).containsExactly("open", "failed");
                assertThat(pretend().pay(link)).isTrue();

                // the gateway took the money, and then cannot be reached: the order waits for the next ask
                pretend().down(true);
                assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.PAYING);
                payments.sweep(soon());
                assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.WAITING);

                // a minute later it can be reached again, and the sweep asks
                pretend().down(false);
                jdbc.sql("update pay_link set ask_at = now() where link = :link").param("link", link).update();
                payments.sweep(soon());
                assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.CONFIRMED);
                assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.PAID);
                assertThat(refunds(order.id())).isEmpty();
            } finally {
                pretend().down(false);
            }
        });
    }

    @Test
    void onlyAnOrderThatWaitsIsPaidAndNotTooOften() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            assertThatThrownBy(() -> payments.start(1, URI.create("http://localhost:4200/pay/1"))).isInstanceOf(NotFound.class);
            assertThatThrownBy(() -> payments.standing(1)).isInstanceOf(NotFound.class);

            long number = place(mug, 1);
            payments.start(number, back(number));
            var order = orders.withNumber(number).orElseThrow();
            jdbc.sql("update pay_link set try = :tries, status = 'cancelled', ask_at = null where order_id = :order")
                    .param("tries", Payments.TRIES).param("order", order.id()).update();
            refused(() -> payments.start(number, back(number)), Payments.TOO_OFTEN);
            assertThat(statuses(order.id())).containsExactly("cancelled");

            // the database never waits for the gateway
            var tx = new TransactionTemplate(transactions);
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> payments.start(number, back(number))))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> payments.sweep(soon())))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void theGatewaysDoorsAreTheirOwn() throws Exception {
        // Razorpay's door is shut while the shop pretends
        var hook = mvc.post().uri("/api/shop/payments/razorpay").contentType(MediaType.APPLICATION_JSON)
                .content("{\"event\":\"payment_link.paid\"}").exchange();
        assertThat(hook).hasStatus(HttpStatus.NOT_FOUND);
        // and nothing else is open here
        assertThat(mvc.get().uri("/api/shop/payments/razorpay").exchange().getResponse().getStatus()).isIn(401, 403);
        assertThat(mvc.get().uri("/api/shop/payments/links").exchange().getResponse().getStatus()).isIn(401, 403);
        assertThat(mvc.delete().uri("/api/shop/payments/pretend/plink_pretendABCDEFGHJKLMNP").exchange()
                .getResponse().getStatus()).isIn(401, 403);
        // a link the pretend gateway does not know
        var gone = mvc.get().uri("/api/shop/payments/pretend/plink_pretendNOSUCHLINK00").exchange();
        assertThat(gone).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(gone.getResponse().getContentAsString()).contains("No such payment");
    }

    /**
     * Runs a test and puts the stock of these things back as it was: the orders that still wait lapse first, so that
     * what they hold is given back before the stock is set.
     */
    private void keeping(List<Long> variants, Runnable test) {
        var before = stock.left(variants);
        try {
            test.run();
        } finally {
            jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
            while (orders.lapse() > 0) {
                // until none waits
            }
            before.forEach(stock::set);
        }
    }

    private Pretend pretend() {
        return (Pretend) gateway;
    }

    /** Places an order of a thing from a browser of its own, as a guest, and gives its number. */
    private long place(long variant, int quantity) {
        var browser = new Browser();
        browser.put(variant, quantity);
        var placed = read(browser.place(form(browser.cart(), phone())));
        assertThat(placed.get("status").asString()).isEqualTo("WAITING");
        return Long.parseLong(placed.get("number").asString().replace("-", ""));
    }

    /** Pays an order on the pretend gateway, as its shopper does, and sees it paid. */
    private void payOnline(long number) {
        var link = link(payments.start(number, back(number)));
        assertThat(pretend().pay(link)).isTrue();
        assertThat(payments.standing(number).standing()).isEqualTo(Payments.Standing.PAID);
    }

    /** The shop's page the gateway sends the shopper back to. */
    private static URI back(long number) {
        return URI.create("http://localhost:4200/pay/" + Orders.shown(number));
    }

    /** The gateway's number of the link a shopper pays on. */
    private static String link(Payments.Started started) {
        var path = started.url().getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** As if a few seconds went by since the shop last asked about the order's links: the shopper's page asks again. */
    private void later(long number) {
        jdbc.sql("""
                update pay_link set asked_at = asked_at - interval '5 seconds'
                 where asked_at is not null and order_id = (select id from orders where number = :n)
                """)
                .param("n", number).update();
    }

    private static Instant soon() {
        return Instant.now().plusSeconds(20);
    }

    private String status(String link) {
        return jdbc.sql("select status from pay_link where link = :link").param("link", link)
                .query(String.class).single();
    }

    /** How the tries to pay an order stand, the newest first. */
    private List<String> statuses(long order) {
        return jdbc.sql("select status from pay_link where order_id = :order order by try desc")
                .param("order", order).query(String.class).list();
    }

    private List<String> refunds(long order) {
        return jdbc.sql("select status from refund where order_id = :order order by id")
                .param("order", order).query(String.class).list();
    }

    /** How the order is paid, and how that stands: "cash due", "online paid", ... */
    private String payment(long order) {
        return jdbc.sql("select method || ' ' || status from payment where order_id = :order")
                .param("order", order).query(String.class).single();
    }

    private int left(long variant) {
        return stock.left(List.of(variant)).getOrDefault(variant, 0);
    }

    /** "Place order" for a cart as the page showed it: its version and total, a new key, a phone and the address. */
    private static Map<String, @Nullable Object> form(JsonNode cart, String phone) {
        var form = new LinkedHashMap<String, @Nullable Object>();
        form.put("key", UUID.randomUUID().toString());
        form.put("version", cart.get("version").asInt());
        form.put("total", cart.get("total").get("door").asString());
        form.put("phone", phone);
        form.putAll(ADDRESS);
        return form;
    }

    /** A number of its own for each order: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** The first kind of a product. */
    private long variant(String slug) {
        return read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices").get(0).get("id").asLong();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String text(MvcTestResult answer) {
        try {
            return answer.getResponse().getContentAsString();
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    private static void refused(ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(Refused.class).hasMessage(message);
    }

    /** A browser of its own on the laptop: it sends the cookies it was given, and keeps those it gets. */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : List.copyOf(cookies.values())) {
                request = request.cookie(cookie);
            }
            var answer = request.with(r -> {
                r.setRemoteAddr("127.0.0.1");
                return r;
            }).exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                if (cookie.getMaxAge() == 0) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie);
                }
            }
            return answer;
        }

        JsonNode put(long variant, int quantity) {
            return read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        JsonNode cart() {
            return read(send(mvc.get().uri("/api/shop/cart")));
        }

        MvcTestResult place(Map<String, @Nullable Object> form) {
            return send(mvc.post().uri("/api/shop/orders").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(form)));
        }
    }
}
