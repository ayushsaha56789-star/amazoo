package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.coupon.Coupons;
import app.shop.orders.CreditNotes;
import app.shop.orders.Invoices;
import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.staff.ActivityLog;
import app.shop.staff.Role;
import app.shop.stock.Stock;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Coupons. Who may change prices makes and stops them on the admin website; a shopper types one in the cart, which
 * shows what it takes off, and the order keeps it: on the order page, on the invoice and on a credit note, each thing
 * after its part of it. Its last use goes to one order, a coupon for one order of each number to one order of each
 * number, and only so many wrong codes are tried from one network. Every test makes coupons of its own, stops them,
 * and puts back the stock it changed.
 */
@ShopTest
class CouponTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final String WITHOUT = " " + Coupons.WITHOUT;
    private static final String TOO_MANY = "Too many coupon codes were tried from your internet connection this hour."
            + " Please try again later.";
    /** The wrong codes one network may try in an hour, as in the cart's MISSES_FROM_ONE_PLACE. */
    private static final int MISSES_FROM_ONE_PLACE = 20;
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
    Returns returns;

    @Autowired
    Invoices invoices;

    @Autowired
    CreditNotes creditNotes;

    @Autowired
    ActivityLog log;

    @Test
    void aPercentComesOffTheThingsAndTheDeliveryGoesByWhatTheyCostBeforeIt() {
        long mug = mug();
        keeping(mug, () -> {
            var owner = Admin.owner(mvc, json, jdbc);
            var code = make(owner, Map.of("percent", 10));
            try {
                var phone = phone();
                var shopper = new Browser();
                shopper.put(mug, 2);
                // small letters and spaces are all right
                var cart = shopper.coupon(" " + code.substring(0, 2).toLowerCase(Locale.ROOT) + " " + code.substring(2));
                var total = cart.get("total");
                assertThat(total.get("items").asString()).isEqualTo("498.00");
                // 498 is under 499, so the delivery is 49, also when the coupon takes the things further down
                assertThat(total.get("delivery").asString()).isEqualTo("49.00");
                // 10% of 498 is 49.80: a coupon takes off whole rupees, rounded down, so the cash has no paise
                assertThat(total.get("door").asString()).isEqualTo("498.00");
                var coupon = total.get("coupon");
                assertThat(coupon.get("code").asString()).isEqualTo(code);
                assertThat(coupon.get("rules").asString()).isEqualTo("10% off");
                assertThat(coupon.get("off").asString()).isEqualTo("49.00");
                assertThat(none(coupon.path("why"))).isTrue();
                assertThat(shopper.read(shopper.checkout("560001")).get("cart").get("total")).isEqualTo(total);

                var placed = shopper.read(shopper.place(orderForm(cart, phone)));
                assertThat(placed.get("total").get("items").asString()).isEqualTo("498.00");
                assertThat(placed.get("total").get("delivery").asString()).isEqualTo("49.00");
                assertThat(placed.get("total").get("door").asString()).isEqualTo("498.00");
                assertThat(placed.get("discount").get("coupon").asString()).isEqualTo(code);
                assertThat(placed.get("discount").get("off").asString()).isEqualTo("49.00");
                var number = placed.get("number").asString();
                shopper.confirm(number, phone);

                // bought: the things leave the cart, and so does the coupon
                var after = shopper.cart();
                assertThat(after.get("lines")).isEmpty();
                assertThat(none(after.get("total").path("coupon"))).isTrue();

                var page = shopper.read(shopper.page(number));
                assertThat(page.get("total")).isEqualTo(placed.get("total"));
                assertThat(page.get("discount")).isEqualTo(placed.get("discount"));
                var line = page.get("lines").get(0);
                assertThat(line.get("sum").asString()).isEqualTo("498.00");
                assertThat(line.get("off").asString()).isEqualTo("49.00");

                // as it is kept, and the cash due at the door
                var order = order(number);
                assertThat(order.coupon()).isEqualTo(code);
                assertThat(order.discount()).isEqualByComparingTo("49.00");
                assertThat(order.total()).isEqualByComparingTo("498.00");
                assertThat(order.lines()).singleElement()
                        .satisfies(l -> assertThat(l.discount()).isEqualByComparingTo("49.00"));
                assertThat(jdbc.sql("select amount from payment where order_id = :id").param("id", order.id())
                        .query(BigDecimal.class).single()).isEqualByComparingTo("498.00");

                // and as who packs sees it
                var packing = owner.with(Role.PACKING).get("/orders/" + number);
                assertThat(packing.get("coupon").asString()).isEqualTo(code);
                assertThat(packing.get("discount").asString()).isEqualTo("₹49");
            } finally {
                stop(owner, code);
            }
        });
    }

    @Test
    void anAmountOffNeedsThingsOfTwiceItAndTheCartSaysHowMuchIsMissing() {
        long mug = mug();
        keeping(mug, () -> {
            var owner = Admin.owner(mvc, json, jdbc);
            var prices = owner.with(Role.PRICES);
            assertThat(prices.refused(HttpMethod.POST, "/coupons",
                    couponForm(newCode(), Map.of("flat", 100, "minItems", 150)), "minItems"))
                    .isEqualTo("With ₹100 off, the things cost at least ₹200: a coupon takes at most half of them off.");
            var code = make(prices, Map.of("flat", 100, "minItems", 600));
            try {
                var shopper = new Browser();
                shopper.put(mug, 2);
                // a coupon that asks for more is taken: the cart says how much more
                var cart = shopper.coupon(code);
                var total = cart.get("total");
                var coupon = total.get("coupon");
                assertThat(coupon.get("rules").asString()).isEqualTo("₹100 off, when your things come to ₹600 or more");
                assertThat(coupon.get("why").asString()).isEqualTo("Add ₹102 more to use this coupon.");
                assertThat(none(coupon.path("off"))).isTrue();
                assertThat(total.get("door").asString()).isEqualTo("547.00");
                // but an order is not placed with it
                refusedAt(shopper.place(orderForm(cart, phone())), "coupon",
                        "Add ₹102 more to use this coupon." + WITHOUT);

                // three come to 747: ₹100 off, and the delivery is free
                total = shopper.put(mug, 3).get("total");
                assertThat(total.get("items").asString()).isEqualTo("747.00");
                assertThat(total.get("delivery").asString()).isEqualTo("0.00");
                assertThat(total.get("coupon").get("off").asString()).isEqualTo("100.00");
                assertThat(none(total.get("coupon").path("why"))).isTrue();
                assertThat(total.get("door").asString()).isEqualTo("647.00");

                // taken out, the things cost what they cost
                total = shopper.dropCoupon().get("total");
                assertThat(none(total.path("coupon"))).isTrue();
                assertThat(total.get("door").asString()).isEqualTo("747.00");
            } finally {
                stop(owner, code);
            }
        });
    }

    @Test
    void aCodeThatCannotBeUsedNowIsRefusedWhenItIsTyped() {
        var owner = Admin.owner(mvc, json, jdbc);
        var today = LocalDate.now(INDIA);
        var shopper = new Browser();
        refusedAt(shopper.typeCoupon("   "), "coupon", "Type the code of your coupon.");
        refusedAt(shopper.typeCoupon("AB-12"), "coupon", Coupons.FORMAT);
        var unknown = newCode();
        refusedAt(shopper.typeCoupon(unknown), "coupon", "There is no coupon " + unknown + ". Please check the letters.");

        var later = make(owner, Map.of("percent", 5, "startsOn", today.plusDays(2).toString()));
        refusedAt(shopper.typeCoupon(later), "coupon",
                "The coupon " + later + " starts on " + day(today.plusDays(2)) + ".");

        var ended = make(owner, Map.of("percent", 5));
        // as if its last day was yesterday
        var end = Coupons.endOf(today.minusDays(1));
        jdbc.sql("update coupon set starts_at = :starts, ends_at = :ends where code = :code")
                .param("starts", Timestamp.from(end.minus(Duration.ofDays(5)))).param("ends", Timestamp.from(end))
                .param("code", ended).update();
        refusedAt(shopper.typeCoupon(ended), "coupon",
                "The coupon " + ended + " ended on " + day(today.minusDays(1)) + ".");
        assertThat(row(owner.get("/coupons"), ended).get("state").asString())
                .isEqualTo("Ended on " + day(today.minusDays(1)));

        // a coupon that is stopped takes nothing off any more, also in a cart that has it
        var stopped = make(owner, Map.of("percent", 5));
        long mug = mug();
        keeping(mug, () -> {
            shopper.put(mug, 1);
            var total = shopper.coupon(stopped).get("total");
            // 5% of 249 is 12.45, so 12, and the delivery of 49
            assertThat(total.get("coupon").get("off").asString()).isEqualTo("12.00");
            assertThat(total.get("door").asString()).isEqualTo("286.00");
            stop(owner, stopped);
            total = shopper.cart().get("total");
            assertThat(total.get("coupon").get("why").asString())
                    .isEqualTo("The coupon " + stopped + " is not given any more.");
            assertThat(total.get("door").asString()).isEqualTo("298.00");
            refusedAt(shopper.typeCoupon(stopped), "coupon", "The coupon " + stopped + " is not given any more.");
        });
        stop(owner, later);
    }

    @Test
    void theOrdersThatHoldACouponUseItAndOneThatLapsesGivesItsUseBack() {
        long mug = mug();
        keeping(mug, () -> {
            var owner = Admin.owner(mvc, json, jdbc);
            var code = make(owner, Map.of("percent", 5, "uses", 1));
            var usedUp = "The coupon " + code + " was used as many times as it may be.";
            try {
                var phone = phone();
                var first = new Browser();
                first.put(mug, 1);
                var number = first.read(first.place(orderForm(first.coupon(code), phone))).get("number").asString();

                // while that order waits for its code, it holds the one use
                var second = new Browser();
                second.put(mug, 1);
                refusedAt(second.typeCoupon(code), "coupon", usedUp);
                var row = row(owner.get("/coupons"), code);
                assertThat(row.get("state").asString()).isEqualTo("Used up");
                assertThat(row.get("used").asInt()).isOne();
                assertThat(row.get("stoppable").asBoolean()).isTrue();

                // but not for the cart that placed it: placing again takes the place of that order
                var cart = first.cart();
                assertThat(cart.get("total").get("coupon").get("off").asString()).isEqualTo("12.00");
                var again = first.read(first.place(orderForm(cart, phone))).get("number").asString();
                assertThat(first.read(first.page(number)).get("status").asString()).isEqualTo("LAPSED");
                assertThat(row(owner.get("/coupons"), code).get("used").asInt()).isOne();

                // an order that lapses gives its use back
                lapse();
                assertThat(first.read(first.page(again)).get("status").asString()).isEqualTo("LAPSED");
                assertThat(row(owner.get("/coupons"), code).get("state").asString()).isEqualTo("On");
                var other = second.coupon(code);
                assertThat(other.get("total").get("coupon").get("off").asString()).isEqualTo("12.00");
                second.read(second.place(orderForm(other, phone())));

                // now the first cart is told, and cannot order with it
                var told = first.cart().get("total").get("coupon");
                assertThat(told.get("why").asString()).isEqualTo(usedUp);
                refusedAt(first.place(orderForm(first.cart(), phone)), "coupon", usedUp + WITHOUT);
            } finally {
                stop(owner, code);
            }
        });
    }

    @Test
    void aCouponForOneOrderOfEachNumberIsRefusedToANumberThatUsedIt() {
        long mug = mug();
        keeping(mug, () -> {
            var owner = Admin.owner(mvc, json, jdbc);
            var code = make(owner, Map.of("percent", 5, "once", true));
            try {
                var phone = phone();
                var number = new Browser().buy(mug, 1, phone, code);
                assertThat(order(number).coupon()).isEqualTo(code);

                // a guest is told at "Place order", when the number is known
                var guest = new Browser();
                guest.put(mug, 1);
                var cart = guest.coupon(code);
                refusedAt(guest.place(orderForm(cart, phone)), "coupon", "The coupon " + code
                        + " was used with this mobile number already: it is for one order of each number." + WITHOUT);
                // another number may
                var placed = guest.read(guest.place(orderForm(cart, phone())));
                assertThat(placed.get("discount").get("coupon").asString()).isEqualTo(code);

                // and a shopper who signed in with the number is told when they type it
                var signedIn = new Browser();
                signedIn.signIn(phone);
                refusedAt(signedIn.typeCoupon(code), "coupon", "The coupon " + code
                        + " was used with your mobile number already: it is for one order of each number.");
            } finally {
                stop(owner, code);
            }
        });
    }

    @Test
    void ofTwoShoppersWhoPlaceAtTheVerySameMomentForItsLastUseOneGetsIt() {
        long mug = mug();
        keeping(mug, () -> {
            var owner = Admin.owner(mvc, json, jdbc);
            var code = make(owner, Map.of("percent", 5, "uses", 1));
            try {
                var a = new Browser();
                var b = new Browser();
                a.put(mug, 1);
                b.put(mug, 1);
                var aForm = orderForm(a.coupon(code), phone());
                var bForm = orderForm(b.coupon(code), phone());

                var answers = atOnce(() -> a.place(aForm), () -> b.place(bForm));
                assertThat(answers).filteredOn(r -> r.getResponse().getStatus() == 200).hasSize(1);
                var told = answers.stream().filter(r -> r.getResponse().getStatus() != 200).findFirst().orElseThrow();
                refusedAt(told, "coupon", "The coupon " + code + " was used as many times as it may be." + WITHOUT);
                assertThat(jdbc.sql("select count(*) from orders where coupon = :code").param("code", code)
                        .query(Integer.class).single()).isOne();
            } finally {
                stop(owner, code);
            }
        });
    }

    @Test
    void theInvoiceAndTheCreditNoteSayWhatWasPaidForEachThingAfterTheCoupon() {
        long mug = mug();
        keeping(mug, () -> {
            var owner = Admin.owner(mvc, json, jdbc);
            var code = make(owner, Map.of("flat", 100, "minItems", 200));
            try {
                var phone = phone();
                var shopper = new Browser();
                var number = shopper.buy(mug, 3, phone, code);
                var packer = owner.with(Role.PACKING);
                deliver(packer, number);
                var order = order(number);
                assertThat(order.total()).isEqualByComparingTo("647.00");

                // the one row of the invoice has all of it
                var bill = invoices.bill(order).orElseThrow();
                assertThat(bill.rows()).singleElement().satisfies(row -> {
                    assertThat(row.quantity()).isEqualTo(3);
                    assertThat(row.each()).isEqualByComparingTo("249.00");
                    assertThat(row.amount()).isEqualByComparingTo("647.00");
                    assertThat(row.detail()).endsWith("₹100 off with the coupon " + code);
                });
                assertThat(bill.totals().amount()).isEqualByComparingTo(order.total());
                assertThat(text(file(shopper.invoice(number))))
                        .contains("The coupon " + code + " took ₹100 off the things; each amount is after its part of it.");

                // one of the three comes back: what was paid for it, 249 less a third of 100, rounded up to the paisa
                shopper.signIn(phone);
                backWithUs(shopper, packer, number);
                assertThat(returned(number).back()).isEqualByComparingTo("215.66");
                owner.with(Role.MONEY).post("/returns/" + number + "/refunded", Map.of("reference", utr()));
                var note = creditNotes.note(returned(number), order(number)).orElseThrow();
                assertThat(note.rows()).singleElement().satisfies(row -> {
                    assertThat(row.quantity()).isOne();
                    assertThat(row.amount()).isEqualByComparingTo("215.66");
                    assertThat(row.detail()).endsWith("₹33.34 off with the coupon " + code);
                });
                assertThat(note.totals().amount()).isEqualByComparingTo("215.66");
                assertThat(text(file(shopper.creditNote(number)))).contains("The order had the coupon " + code
                        + ": each amount is what was paid for the things, after their part of it.");
            } finally {
                stop(owner, code);
            }
        });
    }

    @Test
    void whoMayChangePricesMakesAndStopsCouponsAndEveryChangeIsInTheLog() {
        var owner = Admin.owner(mvc, json, jdbc);
        var prices = owner.with(Role.PRICES);
        var today = LocalDate.now(INDIA);

        // what is wrong is said at its place
        assertThat(refused(prices, "AB", Map.of("percent", 10), "code")).isEqualTo(CouponDesk.CODE);
        assertThat(refused(prices, "DIWALI-10", Map.of("percent", 10), "code")).isEqualTo(CouponDesk.CODE);
        assertThat(refused(prices, newCode(), Map.of("percent", 51), "percent")).isEqualTo(CouponDesk.PERCENT);
        assertThat(refused(prices, newCode(), Map.of("percent", 0), "percent")).isEqualTo(CouponDesk.PERCENT);
        assertThat(refused(prices, newCode(), Map.of("percent", 10.5), "percent")).isEqualTo(CouponDesk.PERCENT);
        assertThat(refused(prices, newCode(), Map.of(), "percent")).isEqualTo("Give a percent off, or an amount off.");
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "flat", 50), "flat"))
                .isEqualTo("A coupon takes a percent off or an amount off, not both.");
        assertThat(refused(prices, newCode(), Map.of("flat", 50, "most", 100, "minItems", 100), "most"))
                .isEqualTo("“Up to” goes with a percent off.");
        assertThat(refused(prices, newCode(), Map.of("flat", 0), "flat")).isEqualTo(CouponDesk.MORE_THAN_0);
        // amounts are whole rupees, so that what a coupon takes off is too
        assertThat(refused(prices, newCode(), Map.of("flat", 10.555), "flat")).isEqualTo(CouponDesk.WHOLE);
        assertThat(refused(prices, newCode(), Map.of("flat", 49.5, "minItems", 100), "flat"))
                .isEqualTo(CouponDesk.WHOLE);
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "most", 199.99), "most"))
                .isEqualTo(CouponDesk.WHOLE);
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "minItems", 998.5), "minItems"))
                .isEqualTo(CouponDesk.WHOLE);
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "minItems", -1), "minItems"))
                .isEqualTo(CouponDesk.NOT_BELOW_0);
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "startsOn", today.minusDays(1).toString()),
                "startsOn")).isEqualTo("A coupon starts today or later.");
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "startsOn", today.plusDays(5).toString(), "endsOn",
                today.plusDays(4).toString()), "endsOn")).isEqualTo("A coupon ends on its first day or later.");
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "endsOn", today.plusYears(11).toString()),
                "endsOn")).isEqualTo("That is more than 10 years from now. Please check the year.");
        assertThat(refused(prices, newCode(), Map.of("percent", 10, "uses", 0), "uses")).isEqualTo(CouponDesk.USES);

        // in capitals, with all it can ask
        var code = newCode();
        var first = today.plusDays(1);
        var last = today.plusDays(30);
        var list = prices.post("/coupons", couponForm(code.toLowerCase(Locale.ROOT), Map.of("percent", 10, "most", 200,
                "minItems", 999, "startsOn", first.toString(), "endsOn", last.toString(), "uses", 100, "once", true)));
        assertThat(list.get("today").asString()).isEqualTo(today.toString());
        assertThat(list.get("coupons").get(0).get("code").asString()).as("the newest first").isEqualTo(code);
        var row = row(list, code);
        var rules = "10% off, up to ₹200, when your things come to ₹999 or more, from " + day(first) + ", until "
                + day(last) + ", for 100 orders in all, one order of each mobile number";
        assertThat(row.get("rules").asString()).isEqualTo(rules);
        assertThat(row.get("state").asString()).isEqualTo("Starts on " + day(first));
        assertThat(row.get("on").asBoolean()).isFalse();
        assertThat(row.get("used").asInt()).isZero();
        assertThat(row.get("uses").asInt()).isEqualTo(100);
        assertThat(row.get("stoppable").asBoolean()).isTrue();

        // one code is one discount, for ever
        assertThat(refused(prices, code, Map.of("flat", 50, "minItems", 100), "code")).isEqualTo("There was a coupon "
                + code + " already. Please choose another code: one code is one discount, for ever.");

        // stopped, it stays in the list; a second press changes nothing
        long id = row.get("id").asLong();
        var stopped = row(prices.post("/coupons/" + id + "/stop", Map.of()), code);
        assertThat(stopped.get("state").asString()).isEqualTo("Stopped on " + day(today));
        assertThat(stopped.get("on").asBoolean()).isFalse();
        assertThat(stopped.get("stoppable").asBoolean()).isFalse();
        prices.post("/coupons/" + id + "/stop", Map.of());
        assertThat(log.read(prices.account(), "coupon", id, null)).extracting(e -> e.sentence()).containsExactly(
                "Stopped the coupon “" + code + "”.", "Made the coupon “" + code + "”: " + rules + ".");
        assertThat(prices.send(HttpMethod.POST, "/coupons/0/stop", Map.of())).hasStatus(HttpStatus.NOT_FOUND);

        // owners may too; the others may only look
        var byOwner = make(owner, Map.of("flat", 25, "minItems", 50));
        assertThat(row(owner.get("/coupons"), byOwner).get("rules").asString())
                .isEqualTo("₹25 off, when your things come to ₹50 or more");
        stop(owner, byOwner);
        var packer = owner.with(Role.PACKING);
        assertThat(packer.send(HttpMethod.POST, "/coupons", couponForm(newCode(), Map.of("percent", 10))))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(packer.send(HttpMethod.POST, "/coupons/" + id + "/stop", Map.of())).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(row(packer.get("/coupons"), code).get("state").asString()).isEqualTo("Stopped on " + day(today));
        assertThat(owner.nobody().send(HttpMethod.GET, "/coupons", null)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void onlySoManyWrongCodesAreLookedAtFromOneNetworkInAnHour() {
        var owner = Admin.owner(mvc, json, jdbc);
        var code = make(owner, Map.of("percent", 5));
        try {
            for (int attempt = 0;; attempt++) {
                long hour = hour();
                var trying = new Browser("203.0.113." + (10 + attempt));
                for (int i = 0; i < MISSES_FROM_ONE_PLACE; i++) {
                    var wrong = newCode();
                    refusedAt(trying.typeCoupon(wrong), "coupon", "There is no coupon " + wrong + ". Please check the letters.");
                }
                // the next is not looked at, even a right one
                var next = trying.typeCoupon(code);
                if (hour != hour() && attempt == 0) {
                    // a new hour started from nothing on the way
                    continue;
                }
                refusedAt(next, "coupon", TOO_MANY);
                break;
            }
            // a right code is not counted, and another network is not held up
            var other = new Browser("203.0.113.200");
            for (int i = 0; i <= MISSES_FROM_ONE_PLACE; i++) {
                other.coupon(code);
            }
        } finally {
            stop(owner, code);
        }
    }

    /** Makes a coupon with a code of its own and these rules, and gives its code. */
    private String make(Admin admin, Map<String, ?> rules) {
        var code = newCode();
        assertThat(row(admin.post("/coupons", couponForm(code, rules)), code).get("code").asString()).isEqualTo(code);
        return code;
    }

    /** What the server said about a field of a coupon that was not made. */
    private static String refused(Admin admin, String code, Map<String, ?> rules, String field) {
        return admin.refused(HttpMethod.POST, "/coupons", couponForm(code, rules), field);
    }

    /** Stops a coupon, so that no other test finds it on. */
    private static void stop(Admin admin, String code) {
        admin.post("/coupons/" + row(admin.get("/coupons"), code).get("id").asLong() + "/stop", Map.of());
    }

    /** A new coupon as the admin website sends it: its code, these rules, and not "once" unless they say so. */
    private static Map<String, Object> couponForm(String code, Map<String, ?> rules) {
        var form = new LinkedHashMap<String, Object>();
        form.put("code", code);
        form.put("once", false);
        form.putAll(rules);
        return form;
    }

    private static JsonNode row(JsonNode list, String code) {
        return Admin.each(list.get("coupons")).filter(c -> c.get("code").asString().equals(code)).findFirst()
                .orElseThrow(() -> new AssertionError("There is no coupon " + code + " in the list."));
    }

    /** A code nobody has: ZQ and ten digits. */
    private static String newCode() {
        return "ZQ" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 10_000_000_000L);
    }

    /** "Place order" for a cart as the page showed it: its version and total, a new key, a phone and the address. */
    private static Map<String, Object> orderForm(JsonNode cart, String phone) {
        var form = new LinkedHashMap<String, Object>();
        form.put("key", UUID.randomUUID().toString());
        form.put("version", cart.get("version").asInt());
        form.put("total", cart.get("total").get("door").asString());
        form.put("phone", phone);
        form.putAll(ADDRESS);
        return form;
    }

    /** A day as the shop says it: "31 December", with the year when it is not this year's. */
    private static String day(LocalDate day) {
        var pattern = day.getYear() == LocalDate.now(INDIA).getYear() ? "d MMMM" : "d MMMM yyyy";
        return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(day);
    }

    private static long hour() {
        return Instant.now().getEpochSecond() / 3600;
    }

    /** Packs, ships and delivers an order. */
    private static void deliver(Admin packer, String number) {
        var path = "/orders/" + number;
        packer.post(path + "/packed", Map.of());
        packer.post(path + "/shipped", Map.of("courier", "Delhivery", "tracking",
                "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
    }

    /** The shopper sends one of the first thing back, a courier collects it and the shop takes it back. */
    private static void backWithUs(Browser shopper, Admin packer, String number) {
        var ask = new LinkedHashMap<String, Object>();
        ask.put("things", List.of(Map.of("position", 0, "quantity", 1)));
        ask.put("reason", "DAMAGED");
        ask.put("refundTo", "UPI");
        ask.put("upi", "asha.rao@okaxis");
        shopper.read(shopper.post("/api/shop/orders/" + number + "/return", ask));
        var path = "/returns/" + number;
        packer.post(path + "/pickup", Map.of("courier", "Shiprocket", "tracking",
                "RT" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/received", Map.of("deliveryBack", false));
    }

    private static String utr() {
        return "UTR" + ThreadLocalRandom.current().nextLong(100_000_000_000L, 999_999_999_999L);
    }

    private Orders.Order order(String number) {
        return orders.withNumber(Orders.number(number).orElseThrow()).orElseThrow();
    }

    private Returns.Return returned(String number) {
        return returns.ofNumber(Orders.number(number).orElseThrow()).orElseThrow();
    }

    /** Runs these at the very same moment, each on a thread of its own, and gives their answers in the same order. */
    @SafeVarargs
    private static List<MvcTestResult> atOnce(Callable<MvcTestResult>... requests) {
        var start = new CyclicBarrier(requests.length);
        var pool = Executors.newFixedThreadPool(requests.length);
        try {
            var waiting = new ArrayList<Future<MvcTestResult>>();
            for (var request : requests) {
                waiting.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return request.call();
                }));
            }
            var answers = new ArrayList<MvcTestResult>();
            for (var answer : waiting) {
                answers.add(answer.get(60, TimeUnit.SECONDS));
            }
            return answers;
        } catch (Exception e) {
            throw new AssertionError("The requests at the same moment did not all finish.", e);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Lets every order that waits lapse, as if its time was over. */
    private void lapse() {
        jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
        while (orders.lapse() > 0) {
            // until none waits
        }
    }

    private void keeping(long variant, Runnable test) {
        var before = stock.left(List.of(variant));
        try {
            test.run();
        } finally {
            lapse();
            before.forEach(stock::set);
        }
    }

    /**
     * A browser of its own, on the laptop unless it is given another address: it sends the cookies it was given,
     * keeps those it gets, and drops those it is told to forget.
     */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());
        private final String address;

        Browser() {
            this("127.0.0.1");
        }

        Browser(String address) {
            this.address = address;
        }

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            List<Cookie> sent;
            synchronized (cookies) {
                sent = List.copyOf(cookies.values());
            }
            for (var cookie : sent) {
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

        /** Sets how many of a thing are in the cart, and gives the cart. */
        JsonNode put(long variant, int quantity) {
            return read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        JsonNode cart() {
            return read(send(mvc.get().uri("/api/shop/cart")));
        }

        /** Types the code of a coupon in the cart. */
        MvcTestResult typeCoupon(String code) {
            return send(mvc.put().uri("/api/shop/cart/coupon").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("code", code))));
        }

        /** Types the code of a coupon that the cart takes, and gives the cart. */
        JsonNode coupon(String code) {
            return read(typeCoupon(code));
        }

        JsonNode dropCoupon() {
            return read(send(mvc.delete().uri("/api/shop/cart/coupon")));
        }

        MvcTestResult checkout(String pin) {
            return send(mvc.get().uri("/api/shop/checkout").param("pin", pin));
        }

        MvcTestResult place(Map<String, ?> form) {
            return post("/api/shop/orders", form);
        }

        /** Confirms an order with the code that came to its phone. */
        void confirm(String number, String phone) {
            var confirmed = read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code(ORDER_CODE, phone))));
            assertThat(confirmed.get("status").asString()).isEqualTo("CONFIRMED");
        }

        /** Buys this many of a thing with this coupon, delivered to Asha Rao, and confirms the order. */
        String buy(long variant, int quantity, String phone, String code) {
            put(variant, quantity);
            var placed = read(place(orderForm(coupon(code), phone)));
            assertThat(placed.get("discount").get("coupon").asString()).isEqualTo(code);
            var number = placed.get("number").asString();
            confirm(number, phone);
            return number;
        }

        /** Signs in with the code that came to this number. */
        void signIn(String phone) {
            read(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", code(SIGN_IN_CODE, phone))));
        }

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult invoice(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number + "/invoice"));
        }

        MvcTestResult creditNote(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number + "/credit-note"));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        JsonNode read(MvcTestResult answer) {
            return CouponTests.this.read(answer);
        }
    }

    /** The newest code of this kind in the test inbox of a phone. */
    private String code(Pattern kind, String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        return read(answer).get("texts").valueStream().map(t -> kind.matcher(t.get("body").asString()))
                .filter(Matcher::matches).findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    private JsonNode read(MvcTestResult answer) {
        var body = answer.getResponse().getContentAsByteArray();
        assertThat(answer.getResponse().getStatus()).as(() -> new String(body, StandardCharsets.UTF_8)).isEqualTo(200);
        return json.readTree(body);
    }

    /** Refused, with the message at the field it is about. */
    private void refusedAt(MvcTestResult answer, String field, String message) {
        var body = answer.getResponse().getContentAsByteArray();
        assertThat(answer.getResponse().getStatus()).as(() -> new String(body, StandardCharsets.UTF_8))
                .isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        assertThat(json.readTree(body).path("fields").path(field).asString()).isEqualTo(message);
    }

    /** The bytes of a file, after making sure it came. */
    private static byte[] file(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return answer.getResponse().getContentAsByteArray();
    }

    /** The words of a paper, each run of spaces and line ends as one space: a long note may go over two lines. */
    private static String text(byte[] pdf) {
        try (var doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean none(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }
}
