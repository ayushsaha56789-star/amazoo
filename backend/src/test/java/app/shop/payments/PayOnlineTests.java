package app.shop.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.platform.Refused;
import app.shop.platform.Rupees;
import app.shop.staff.Role;
import app.shop.staff.SignedIn;
import app.shop.stock.Stock;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Paying online at the checkout, with the pretend gateway, as on a laptop: a guest types the code texted to their
 * number first, a shopper signed in with it does not; the money confirms the order, also up to an hour after it
 * lapsed while its things are still there; later money goes back by itself, and its shopper is told; what was paid
 * for an order that is cancelled or not delivered goes back too, and so does the money of things sent back, once they
 * are back with the shop. Every test uses numbers of its own and puts back the stock it changed.
 */
@ShopTest
class PayOnlineTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final String UMBRELLA = "wide-umbrella-one-hand-open";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final String MANY_UNPAID = "Several orders from your network wait for their payment or their code.";
    private static final String MANY_WAITING = "Several orders from your network wait for their code.";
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

    @Test
    void aGuestTypesTheCodeThenPaysAndTheMoneyConfirmsTheOrder() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var shopper = new Shopper();
            shopper.put(mug, 2);
            var placed = read(shopper.place(true));
            assertThat(placed.get("status").asString()).isEqualTo("WAITING");
            assertThat(placed.get("pay").asString()).isEqualTo("ONLINE");
            assertThat(placed.get("checked").asBoolean()).isFalse();
            assertThat(placed.get("again").asInt()).isPositive();
            var shown = placed.get("number").asString();
            long number = digits(shown);
            // its things are held while it waits
            assertThat(left(mug)).isEqualTo(before - 2);
            assertThat(payment(number)).isEqualTo("online waiting");

            // the code first: so that an order with a mistyped number is never paid into a stranger's account
            refusedAt(shopper.pay(shown), "code", Orders.CODE_FIRST);
            var checked = read(shopper.typeCode(shown));
            assertThat(checked.get("status").asString()).isEqualTo("WAITING");
            assertThat(checked.get("checked").asBoolean()).isTrue();
            assertThat(checked.get("again").asInt()).isZero();
            // a second press finds it checked
            assertThat(read(shopper.typeCode(shown)).get("checked").asBoolean()).isTrue();
            var page = read(shopper.page(shown));
            assertThat(page.get("payment").asString()).isEqualTo("Online, not paid yet");
            assertThat(page.get("pay").asString()).isEqualTo("ONLINE");
            assertThat(page.get("paid").asBoolean()).isFalse();
            assertThat(page.get("checked").asBoolean()).isTrue();
            assertThat(standing(shopper.paying(shown))).isEqualTo("NOT_PAID");

            var asked = Instant.now();
            var started = read(shopper.pay(shown));
            var url = URI.create(started.get("url").asString());
            // the gateway's page, on the address the shopper came to, which sends them back to the page of the order
            assertThat(url.toString()).startsWith("http://localhost/api/shop/payments/pretend/plink_pretend");
            assertThat(pretend().link(link(url)).orElseThrow().asked().back())
                    .isEqualTo(URI.create("http://localhost/orders/" + shown));
            // its things stay held while the shopper pays, and a little longer
            assertThat(orders.withNumber(number).orElseThrow().until())
                    .isAfter(asked.plus(Payments.PAY_WITHIN).plus(Payments.GRACE).minusSeconds(30));
            // a second tap on "Pay": the same page
            assertThat(read(shopper.pay(shown)).get("url").asString()).isEqualTo(url.toString());
            var paying = read(shopper.paying(shown));
            assertThat(paying.get("standing").asString()).isEqualTo("PAYING");
            assertThat(paying.get("url").asString()).isEqualTo(url.toString());

            assertThat(pretend().pay(link(url))).isTrue();
            // the page of the order asks again a few seconds later
            later(number);
            assertThat(standing(shopper.paying(shown))).isEqualTo("PAID");
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            assertThat(order.paid()).isTrue();
            assertThat(payment(number)).isEqualTo("online paid");
            // sold: they stay off the shelf, and leave the cart
            assertThat(left(mug)).isEqualTo(before - 2);
            assertThat(shopper.cart().get("lines")).isEmpty();
            // the text says it is paid, with nothing to pay at the door
            assertThat(texts(shopper.phone).getFirst())
                    .contains("order " + shown + " is placed and paid", "nothing to pay when it comes");
            assertThat(texts(shopper.phone)).noneMatch(text -> text.contains("in cash"));
            page = read(shopper.page(shown));
            assertThat(page.get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(page.get("payment").asString()).isEqualTo("Paid online");
            assertThat(page.get("paid").asBoolean()).isTrue();
            assertThat(page.get("canCancel").asBoolean()).isTrue();
            assertThat(read(shopper.get("/api/shop/orders")).valueStream().map(o -> o.get("number").asString()))
                    .contains(shown);
            // paid once
            refusedAt(shopper.pay(shown), "pay", Payments.PAID);
            assertThat(refunds(number)).isEmpty();
        });
    }

    @Test
    void anOrderPaidInCashIsNotPaidOnlineAndOnlyItsMoneyConfirmsAnOrderPaidOnline() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var cash = new Shopper();
            cash.put(mug, 1);
            var placed = read(cash.place(false));
            assertThat(placed.get("pay").asString()).isEqualTo("CASH");
            var shown = placed.get("number").asString();
            long number = digits(shown);
            refusedAt(cash.pay(shown), "pay", Orders.AT_THE_DOOR);
            refusedAt(cash.paying(shown), "pay", Orders.AT_THE_DOOR);
            // nor from within the shop: and the gateway was not asked
            refused(() -> payments.start(number, URI.create("http://localhost/orders/" + shown)), Orders.AT_THE_DOOR);
            assertThat(links(number)).isZero();
            // its code confirms it, as ever
            assertThat(read(cash.typeCode(shown)).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(payment(number)).isEqualTo("cash due");

            var online = new Shopper();
            long paidOnline = online.placeOnline(mug, 1);
            assertThatThrownBy(() -> orders.confirm(paidOnline)).isInstanceOf(IllegalStateException.class);
            assertThat(orders.withNumber(paidOnline).orElseThrow().status()).isEqualTo(Orders.Status.WAITING);
            assertThat(payment(paidOnline)).isEqualTo("online waiting");
        });
    }

    @Test
    void aShopperSignedInWithTheNumberPaysWithoutACode() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = new Shopper();
            shopper.signIn();
            shopper.put(mug, 1);
            var placed = read(shopper.place(true));
            assertThat(placed.get("status").asString()).isEqualTo("WAITING");
            assertThat(placed.get("checked").asBoolean()).isTrue();
            assertThat(placed.get("again").asInt()).isZero();
            var shown = placed.get("number").asString();
            long number = digits(shown);
            // no code was sent for it, nor is one when asked for
            assertThat(read(shopper.post("/api/shop/orders/" + shown + "/code", Map.of())).get("again").asInt())
                    .isZero();
            assertThat(texts(shopper.phone)).noneMatch(text -> ORDER_CODE.matcher(text).matches());

            shopper.payAll(number);
            assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.CONFIRMED);
            assertThat(shopper.cart().get("lines")).isEmpty();
            assertThat(texts(shopper.phone).getFirst()).contains("order " + shown + " is placed and paid");
        });
    }

    @Test
    void moneyThatComesWithinAnHourAfterTheOrderLapsedStillConfirmsIt() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var shopper = new Shopper();
            long number = shopper.placeOnline(mug, 1);
            var shown = Orders.shown(number);
            var url = shopper.startPaying(number);
            // the shopper took long on the gateway's page: the order lapsed, and gave its things back
            lapse(number);
            assertThat(left(mug)).isEqualTo(before);
            refusedAt(shopper.pay(shown), "pay", Payments.NOT_WAITING);

            // their money comes all the same, and the things are still there: the order is placed after all
            assertThat(pretend().pay(link(url))).isTrue();
            assertThat(standing(shopper.paying(shown))).isEqualTo("PAID");
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            assertThat(payment(number)).isEqualTo("online paid");
            assertThat(left(mug)).isEqualTo(before - 1);
            assertThat(refunds(number)).isEmpty();
            assertThat(shopper.cart().get("lines")).isEmpty();
            assertThat(texts(shopper.phone).getFirst()).contains("order " + shown + " is placed and paid");
        });
    }

    @Test
    void laterMoneyGoesBackByItselfAndItsShopperIsTold() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            // more than an hour after the order lapsed
            var late = new Shopper();
            long first = late.placeOnline(mug, 1);
            var firstLink = late.startPaying(first);
            lapse(first);
            jdbc.sql("update orders set until = now() - interval '61 minutes' where number = :n").param("n", first)
                    .update();
            goesBack(late, first, firstLink);

            // its shopper placed another order since, which waits: that one is seen, not this one
            var again = new Shopper();
            long second = again.placeOnline(mug, 1);
            var secondLink = again.startPaying(second);
            lapse(second);
            assertThat(read(again.place(false)).get("status").asString()).isEqualTo("WAITING");
            goesBack(again, second, secondLink);

            // its things were sold in the meantime
            var sold = new Shopper();
            long third = sold.placeOnline(mug, 1);
            var thirdLink = sold.startPaying(third);
            lapse(third);
            stock.set(mug, 0);
            goesBack(sold, third, thirdLink);
        });
    }

    @Test
    void anOrderWaitsForItsMoneyAnHourAtMost() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = new Shopper();
            long number = shopper.placeOnline(mug, 1);
            var shown = Orders.shown(number);
            // placed 50 minutes ago and still waiting: a new payment of 20 minutes would hold its things too long
            placedAgo(number, 50);
            refusedAt(shopper.pay(shown), "pay", Orders.PAY_LATE);
            // the gateway was not asked, and the order waits as it did
            assertThat(links(number)).isZero();
            assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.WAITING);

            // placed 30 minutes ago: there is time to pay
            placedAgo(number, 30);
            shopper.startPaying(number);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.until()).isBefore(order.placedAt().plusSeconds(3600).plusSeconds(1));
            assertThat(order.until()).isAfter(Instant.now().plus(Payments.PAY_WITHIN));
        });
    }

    @Test
    void whatWasPaidForAnOrderThatIsCancelledGoesBack() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var shopper = new Shopper();
            long number = shopper.placeOnline(mug, 2);
            var shown = Orders.shown(number);
            shopper.payAll(number);

            var page = read(shopper.post("/api/shop/orders/" + shown + "/cancel", Map.of()));
            assertThat(page.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(page.get("paid").asBoolean()).isTrue();
            assertThat(page.get("payment").asString()).isEqualTo("Paid online");
            assertThat(left(mug)).isEqualTo(before);
            // the payment stays as it came; what goes back is a refund of its own, of all of it
            assertThat(payment(number)).isEqualTo("online paid");
            assertThat(refunds(number)).containsExactly("pending");
            var order = orders.withNumber(number).orElseThrow();
            assertThat(refunded(number)).isEqualByComparingTo(order.total());
            assertThat(texts(shopper.phone).getFirst()).contains("order " + shown + " is cancelled, as you asked",
                    "you paid goes back to how you paid");
            // pressed twice, nothing more goes back
            read(shopper.post("/api/shop/orders/" + shown + "/cancel", Map.of()));
            assertThat(refunds(number)).containsExactly("pending");

            payments.sweep(soon());
            assertThat(refunds(number)).containsExactly("sent");
            refused(() -> payments.giveBack(number, new BigDecimal("1.00"), null, null), Payments.TOO_MUCH);
            assertThat(standing(shopper.paying(shown))).isEqualTo("PAID");
        });
    }

    @Test
    void whatWasPaidForAnOrderThatIsNotDeliveredGoesBack() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = new Shopper();
            long number = shopper.placeOnline(mug, 1);
            var shown = Orders.shown(number);
            shopper.payAll(number);
            orders.pack(number);
            orders.ship(number, "Delhivery", parcel(), null);
            long staff = new Staff().account();

            // refused at the door: it comes back to the shop, and all that was paid goes back, its delivery too
            orders.notDelivered(number, Orders.Undelivered.REFUSED, "", staff);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.RETURNING);
            assertThat(payment(number)).isEqualTo("online paid");
            assertThat(refunds(number)).containsExactly("pending");
            assertThat(refunded(number)).isEqualByComparingTo(order.total());
            assertThat(texts(shopper.phone).getFirst()).contains("order " + shown + " could not be delivered",
                    "the " + sms(Rupees.of(order.total())) + " you paid goes back to how you paid");
            // said twice, nothing more goes back
            orders.notDelivered(number, Orders.Undelivered.REFUSED, "", staff);
            assertThat(refunds(number)).containsExactly("pending");

            payments.sweep(soon());
            assertThat(refunds(number)).containsExactly("sent");
            refused(() -> payments.giveBack(number, new BigDecimal("1.00"), null, null), Payments.TOO_MUCH);
        });
    }

    @Test
    void thingsSentBackFromAnOrderPaidOnlineGetTheirMoneyBackToHowItWasPaid() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            var shopper = new Shopper();
            long number = shopper.placeOnline(mug, 2);
            var shown = Orders.shown(number);
            shopper.payAll(number);
            delivered(number);
            var path = "/api/shop/orders/" + shown + "/return";
            var page = read(shopper.page(shown));
            assertThat(page.get("canReturn").asBoolean()).isTrue();
            var each = new BigDecimal(page.get("lines").get(0).get("each").asString());
            var money = sms(Rupees.of(each));
            var one = List.of(Map.of("position", 0, "quantity", 1));

            // a guest's browser may be one that others use too: only the account of the order sends its things back
            refusedAt(shopper.post(path, Map.of("things", one)), "signIn",
                    "Please sign in with the number of this order first. Then you can send things back.");
            shopper.signIn();
            // its money goes back to how it was paid, and nowhere else
            refusedAt(shopper.post(path, Map.of("things", one, "refundTo", "UPI", "upi", "asha.rao@okaxis")),
                    "refundTo", "This order was paid online, so its money goes back to how it was paid.");

            var asked = read(shopper.post(path, Map.of("things", one, "reason", "DAMAGED",
                    "words", "The handle came off")));
            var note = asked.get("returning");
            assertThat(note.get("step").asString()).isEqualTo("ASKED");
            assertThat(note.get("sentTo").asString()).isEqualTo("how it was paid");
            assertThat(new BigDecimal(note.get("money").asString())).isEqualByComparingTo(each);
            assertThat(texts(shopper.phone).getFirst()).contains("we have your return of order " + shown + ": 1 thing.",
                    "When it is back with us and checked, " + money + " goes back to how you paid.");
            assertThat(refunds(number)).isEmpty();

            var staff = new Staff();
            var desk = "/returns/" + shown;
            staff.post(desk + "/pickup", Map.of("courier", "Shiprocket", "tracking", parcel()));
            int before = left(mug);
            var received = staff.post(desk + "/received", Map.of("deliveryBack", false));
            assertThat(received.get("step").asString()).isEqualTo("RECEIVED");
            assertThat(received.get("refundTo").asString()).isEqualTo("SOURCE");
            assertThat(received.get("sentTo").asString()).isEqualTo("how it was paid");
            assertThat(left(mug)).isEqualTo(before + 1);
            // its money is on its way back by itself: nobody sends it, nor needs to know where it goes
            assertThat(refunds(number)).containsExactly("pending");
            assertThat(refunded(number)).isEqualByComparingTo(each);
            assertThat(texts(shopper.phone).getFirst()).contains("your return of order " + shown
                    + " is back with us and fine. We send " + money + " back to how you paid");
            refusedAt(staff.send(desk + "/details", Map.of()), "step", Returns.BACK_ONLINE);
            refusedAt(staff.send(desk + "/refunded", Map.of("reference", "UTR123456789012")), "reference",
                    Returns.BACK_ONLINE);
            // taken back twice, its money goes back once
            assertThat(staff.post(desk + "/received", Map.of("deliveryBack", false)).get("step").asString())
                    .isEqualTo("RECEIVED");
            assertThat(refunds(number)).containsExactly("pending");

            // the gateway sent it: the return is over, with its credit note and a text
            payments.sweep(soon());
            assertThat(refunds(number)).containsExactly("sent");
            var done = staff.get(desk);
            assertThat(done.get("step").asString()).isEqualTo("REFUNDED");
            // the shop's own number of the refund, which the gateway keeps too; nobody of the staff sent it
            assertThat(done.get("reference").asString()).startsWith("R").hasSize(16);
            assertThat(none(done.path("refundedBy"))).isTrue();
            assertThat(done.get("creditNote").asString()).isNotBlank();
            assertThat(texts(shopper.phone).getFirst()).contains("we sent " + money
                    + " back to how you paid, for your return of order " + shown + ".");
            var mine = read(shopper.page(shown)).get("returning");
            assertThat(mine.get("step").asString()).isEqualTo("REFUNDED");
            assertThat(none(mine.path("reference"))).isTrue();
            assertThat(mine.get("creditNote").asString()).isEqualTo(done.get("creditNote").asString());
            assertThat(staff.log(number)).contains("Took back the return of order " + shown + ": 1 thing is back on"
                    + " the shelf. Its money goes back online by itself, to how the order was paid.");
            // the mug that stays was paid for, and stays paid
            payments.sweep(soon());
            assertThat(refunds(number)).containsExactly("sent");
            assertThat(standing(shopper.paying(shown))).isEqualTo("PAID");
        });
    }

    @Test
    void anOrderOverTheCashLimitIsPaidOnline() {
        long umbrella = variant(UMBRELLA);
        keeping(List.of(umbrella), () -> {
            stock.set(umbrella, 20);
            var shopper = new Shopper();
            shopper.put(umbrella, 9);
            refusedAt(shopper.place(false), "total",
                    "Cash orders go up to ₹5,000. Take something out, or save it for later.");
            var placed = read(shopper.place(true));
            assertThat(placed.get("status").asString()).isEqualTo("WAITING");
            var shown = placed.get("number").asString();
            assertThat(read(shopper.typeCode(shown)).get("checked").asBoolean()).isTrue();
            shopper.payAll(digits(shown));
            var order = orders.withNumber(digits(shown)).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            assertThat(order.total()).isGreaterThan(new BigDecimal("5000"));
        });
    }

    @Test
    @Transactional
    void aNetworkHasAFewOrdersThatWaitForTheirMoney() {
        // without the codes of the other tests, which could make the shop busy
        jdbc.sql("delete from phone_code").update();
        long mug = variant(MUG);
        stock.set(mug, 100);
        var home = "198.18.9.1";
        for (int i = 0; i < 3; i++) {
            var shopper = new Shopper(home);
            shopper.put(mug, 1);
            assertThat(read(shopper.place(true)).get("status").asString()).isEqualTo("WAITING");
        }
        var more = new Shopper(home);
        more.put(mug, 1);
        refusedWith(more.place(true), MANY_UNPAID);
        refusedWith(more.place(false), MANY_WAITING);
    }

    /** The money for a lapsed order that can no longer be placed goes back whole, and its shopper is told. */
    private void goesBack(Shopper shopper, long number, URI link) {
        var shown = Orders.shown(number);
        assertThat(pretend().pay(link(link))).isTrue();
        assertThat(standing(shopper.paying(shown))).isEqualTo("GOING_BACK");
        var order = orders.withNumber(number).orElseThrow();
        assertThat(order.status()).isEqualTo(Orders.Status.LAPSED);
        assertThat(order.paid()).isFalse();
        assertThat(payment(number)).isEqualTo("online void");
        assertThat(refunds(number)).containsExactly("pending");
        assertThat(refunded(number)).isEqualByComparingTo(order.total());
        assertThat(texts(shopper.phone).getFirst()).contains("could not use your payment", "for order " + shown,
                "goes back to how you paid");
        assertThat(read(shopper.page(shown)).get("payment").asString()).isEqualTo("Online, not paid");
        payments.sweep(soon());
        assertThat(refunds(number)).containsExactly("sent");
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

    /** The gateway's number of the link on this page. */
    private static String link(URI url) {
        var path = url.getPath();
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

    /** The order's time ends: it lapses, and gives back what it held. */
    private void lapse(long number) {
        jdbc.sql("update orders set until = now() - interval '1 second' where number = :n").param("n", number)
                .update();
        while (orders.lapse() > 0) {
            // until none is due
        }
        assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.LAPSED);
    }

    /** As if the order was placed so many minutes ago. */
    private void placedAgo(long number, int minutes) {
        jdbc.sql("update orders set placed_at = now() - make_interval(mins => :minutes) where number = :n")
                .param("minutes", minutes).param("n", number).update();
    }

    /** Packed, handed to the courier, out for delivery and at the door. */
    private void delivered(long number) {
        orders.pack(number);
        orders.ship(number, "Delhivery", parcel(), null);
        orders.out(number);
        orders.deliver(number);
    }

    /** A courier's number of a parcel of its own. */
    private static String parcel() {
        return "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999);
    }

    private static Instant soon() {
        return Instant.now().plusSeconds(20);
    }

    /** How the refunds of an order stand, the first first. */
    private List<String> refunds(long number) {
        return jdbc.sql("""
                select r.status from refund r join orders o on o.id = r.order_id where o.number = :n order by r.id
                """)
                .param("n", number).query(String.class).list();
    }

    /** All that goes back of an order. */
    private BigDecimal refunded(long number) {
        return jdbc.sql("""
                select coalesce(sum(r.amount), 0) from refund r join orders o on o.id = r.order_id where o.number = :n
                """)
                .param("n", number).query(BigDecimal.class).single();
    }

    /** How the order is paid, and how that stands: "online waiting", "online paid", "cash due", ... */
    private String payment(long number) {
        return jdbc.sql("""
                select p.method || ' ' || p.status from payment p join orders o on o.id = p.order_id
                 where o.number = :n
                """)
                .param("n", number).query(String.class).single();
    }

    /** How many tries to pay the order were written down. */
    private int links(long number) {
        return jdbc.sql("select count(*) from pay_link l join orders o on o.id = l.order_id where o.number = :n")
                .param("n", number).query(Integer.class).single();
    }

    private int left(long variant) {
        return stock.left(List.of(variant)).getOrDefault(variant, 0);
    }

    /** A number of its own for each shopper: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** The first kind of a product. */
    private long variant(String slug) {
        return read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices").get(0).get("id").asLong();
    }

    private static long digits(String shown) {
        return Long.parseLong(shown.replace("-", ""));
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private String standing(MvcTestResult answer) {
        return read(answer).get("standing").asString();
    }

    private static boolean none(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    /** An amount as a text has it: a phone shows no ₹ without Unicode. */
    private static String sms(String amount) {
        return amount.replace("₹", "Rs. ");
    }

    /** The texts a phone got, the newest first. */
    private List<String> texts(String phone) {
        return read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts")
                .valueStream().map(text -> text.get("body").asString()).toList();
    }

    /** The newest code of this kind texted to a phone. */
    private String newest(Pattern code, String phone) {
        return texts(phone).stream().map(code::matcher).filter(Matcher::matches).findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** Refused, with the message at the field it is about. */
    private void refusedAt(MvcTestResult answer, String field, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var fields = json.readTree(answer.getResponse().getContentAsByteArray()).get("fields");
        assertThat(fields.get(field).asString()).isEqualTo(message);
    }

    private static void refusedWith(MvcTestResult answer, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(message);
    }

    private static void refused(ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(Refused.class).hasMessage(message);
    }

    /** A member of the staff who may do all, on the admin server: a new account each time. */
    private final class Staff {

        private final MockHttpSession session = SignedIn.as(jdbc, Role.OWNER);

        long account() {
            return SignedIn.account(session);
        }

        JsonNode get(String path) {
            return read(mvc.get().uri("/api/admin" + path).session(session).exchange());
        }

        MvcTestResult send(String path, Map<String, ?> body) {
            return mvc.post().uri("/api/admin" + path).session(session).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
        }

        JsonNode post(String path, Map<String, ?> body) {
            return read(send(path, body));
        }

        /** What the log says was done to the order. */
        List<String> log(long number) {
            return get("/log?subject=order&id=" + orders.withNumber(number).orElseThrow().id()).valueStream()
                    .map(entry -> entry.get("sentence").asString()).toList();
        }
    }

    /** A shopper with a browser and a mobile number of their own: the browser keeps the cookies it is given. */
    private final class Shopper {

        final String phone = phone();
        private final String address;
        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

        Shopper() {
            this("127.0.0.1");
        }

        Shopper(String address) {
            this.address = address;
        }

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : List.copyOf(cookies.values())) {
                request = request.cookie(cookie);
            }
            var answer = request.with(r -> {
                r.setRemoteAddr(address);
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

        MvcTestResult get(String path) {
            return send(mvc.get().uri(path));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        void put(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        JsonNode cart() {
            return read(get("/api/shop/cart"));
        }

        /** "Place order" for the cart as the page shows it: paid online, or in cash at the door. */
        MvcTestResult place(boolean online) {
            var cart = cart();
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            form.put("pay", online ? "ONLINE" : "CASH");
            return post("/api/shop/orders", form);
        }

        /** Types the newest code texted for an order. */
        MvcTestResult typeCode(String shown) {
            return post("/api/shop/orders/" + shown + "/confirm", Map.of("code", newest(ORDER_CODE, phone)));
        }

        /** Orders this many of a thing, to be paid online, and types the code: gives the order's number. */
        long placeOnline(long variant, int quantity) {
            put(variant, quantity);
            var placed = read(place(true));
            assertThat(placed.get("status").asString()).isEqualTo("WAITING");
            var shown = placed.get("number").asString();
            assertThat(read(typeCode(shown)).get("checked").asBoolean()).isTrue();
            return digits(shown);
        }

        MvcTestResult pay(String shown) {
            return post("/api/shop/orders/" + shown + "/pay", Map.of());
        }

        MvcTestResult paying(String shown) {
            return get("/api/shop/orders/" + shown + "/paying");
        }

        MvcTestResult page(String shown) {
            return get("/api/shop/orders/" + shown);
        }

        /** Taps "Pay": the gateway's page. */
        URI startPaying(long number) {
            return URI.create(read(pay(Orders.shown(number))).get("url").asString());
        }

        /** Pays the order on the gateway's page, and sees it paid once back. */
        void payAll(long number) {
            assertThat(pretend().pay(link(startPaying(number)))).isTrue();
            later(number);
            assertThat(standing(paying(Orders.shown(number)))).isEqualTo("PAID");
        }

        /** Asks for a sign-in code, reads it from the test inbox and signs in with it. */
        void signIn() {
            read(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", newest(SIGN_IN_CODE, phone))));
        }
    }
}
