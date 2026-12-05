package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.orders.Orders;
import app.shop.price.Prices;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The checkout with cash on delivery, as the shop website does it: one button places the order and holds its things
 * for 15 minutes, and the code texted to the phone confirms it. A double tap is one order; of two shoppers for the
 * last one, the second is told at once; and the total is the same in the cart, at the checkout and on the order. Every
 * test uses numbers of its own and puts back the stock it changed; until phase 5 the texts are read from the test
 * inbox.
 */
@ShopTest
class OrderTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final String UMBRELLA = "wide-umbrella-one-hand-open";
    private static final String LAMP = "reading-lamp-warm-light";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.");
    private static final String QUICKER = "Someone was quicker: ";
    private static final String LOOK_AGAIN = "Please look at your cart again.";
    private static final String NOT_RIGHT = "That code is not right.";
    private static final String MANY_WAITING = "Several orders from your network wait for their code. Please type the"
            + " code of one of them, sign in first, or try again in 15 minutes.";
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
    Prices prices;

    @Autowired
    Orders orders;

    @Test
    void aGuestOrdersWithOneButtonAndTheCodeFromTheText() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 2);
            var cart = browser.cart();
            // 2 × 249 is under 499, so delivery is 49
            assertThat(cart.get("total").get("door").asString()).isEqualTo("547.00");

            var page = read(browser.checkout("560001"));
            assertThat(page.get("cart").get("total")).isEqualTo(cart.get("total"));
            assertThat(page.get("cart").get("arrival")).isEqualTo(cart.get("arrival"));
            assertThat(page.get("city").asString()).isEqualTo("Bengaluru");
            assertThat(page.get("state").asString()).isEqualTo("Karnataka");
            assertThat(page.get("states").valueStream().map(JsonNode::asString).toList()).contains("Karnataka", "Delhi");
            assertThat(page.has("phone")).isFalse();
            assertThat(page.has("address")).isFalse();

            var asked = Instant.now();
            // spaces and invisible characters go
            var placed = read(browser.place(with(form(cart, phone), "name", "  Asha​  Rao ")));
            assertThat(placed.get("status").asString()).isEqualTo("WAITING");
            assertThat(placed.get("number").asString()).matches("[1-9]\\d{2}-\\d{3}-\\d{3}");
            assertThat(placed.get("phone").asString()).isEqualTo(shown(phone));
            assertThat(placed.get("again").asInt()).isBetween(1, 30);
            assertThat(placed.get("total").get("door").asString()).isEqualTo("547.00");
            assertThat(placed.get("arrival")).isEqualTo(cart.get("arrival"));
            assertThat(orderTexts(phone)).hasSize(1);
            // held for 15 minutes: nobody else can buy these two meanwhile
            assertThat(left(mug)).isEqualTo(before - 2);
            var held = Duration.ofMinutes(15);
            assertThat(Instant.parse(placed.get("until").asString()))
                    .isBetween(asked.plus(held).minusSeconds(5), Instant.now().plus(held).plusSeconds(5));

            var number = placed.get("number").asString();
            refusedAt(browser.confirm(number, wrong(orderCode(phone))), "code", NOT_RIGHT + " 4 tries left.");
            assertThat(read(browser.confirm(number, orderCode(phone))).get("status").asString()).isEqualTo("CONFIRMED");
            // a second press finds it confirmed
            assertThat(read(browser.confirm(number, orderCode(phone))).get("status").asString()).isEqualTo("CONFIRMED");
            // bought: they leave the cart, and they stay sold
            assertThat(browser.cart().get("lines")).isEmpty();
            assertThat(left(mug)).isEqualTo(before - 2);

            var order = read(browser.order(number));
            assertThat(order.get("number").asString()).isEqualTo(number);
            assertThat(order.get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(order.has("until")).isFalse();
            assertThat(order.get("phone").asString()).isEqualTo(shown(phone));
            assertThat(order.get("total")).isEqualTo(placed.get("total"));
            assertThat(order.get("arrival")).isEqualTo(cart.get("arrival"));
            assertThat(order.get("payment").asString()).isEqualTo("Cash on delivery");
            assertThat(order.get("address").get("name").asString()).isEqualTo("Asha Rao");
            assertThat(order.get("address").get("house").asString()).isEqualTo(ADDRESS.get("house"));
            assertThat(order.get("address").get("pin").asString()).isEqualTo("560001");
            var line = order.get("lines").get(0);
            assertThat(line.get("slug").asString()).isEqualTo(MUG);
            assertThat(line.get("name").asString()).isEqualTo("Chai mug, 320 ml");
            assertThat(line.get("quantity").asInt()).isEqualTo(2);
            assertThat(line.get("each").asString()).isEqualTo("249.00");
            assertThat(line.get("sum").asString()).isEqualTo("498.00");
            assertThat(line.get("picture")).isEqualTo(cart.get("lines").get(0).get("picture"));

            // the cash is due at the door, and every step is on record
            assertThat(jdbc.sql("select p.status from payment p join orders o on o.id = p.order_id where o.number = :n")
                    .param("n", digits(number)).query(String.class).single()).isEqualTo("due");
            assertThat(jdbc.sql("""
                    select h.status from order_status_history h join orders o on o.id = h.order_id
                    where o.number = :n order by h.id
                    """).param("n", digits(number)).query(String.class).list()).containsExactly("placed", "confirmed");

            // nobody else sees it
            assertThat(new Browser().order(number)).hasStatus(HttpStatus.NOT_FOUND);
        });
    }

    @Test
    void aDoubleTapPlacesOneOrderAndSendsOneText() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var form = form(browser.cart(), phone);
            var first = read(browser.place(form));
            var second = read(browser.place(form));
            assertThat(second.get("number")).isEqualTo(first.get("number"));
            assertThat(second.get("status").asString()).isEqualTo("WAITING");
            assertThat(second.get("again").asInt()).isPositive();

            // and two taps at the very same moment
            var otherPhone = phone();
            var other = new Browser();
            other.put(mug, 1);
            var otherForm = form(other.cart(), otherPhone);
            var both = atOnce(() -> other.place(otherForm), () -> other.place(otherForm));
            assertThat(read(both.get(0)).get("number")).isEqualTo(read(both.get(1)).get("number"));

            assertThat(orderTexts(phone)).hasSize(1);
            assertThat(orderTexts(otherPhone)).hasSize(1);
            assertThat(jdbc.sql("select count(*) from orders where phone in (:a, :b)")
                    .param("a", "+91" + phone).param("b", "+91" + otherPhone).query(Integer.class).single()).isEqualTo(2);
            assertThat(left(mug)).isEqualTo(before - 2);
        });
    }

    @Test
    void ofTwoShoppersForTheLastOneTheSecondIsToldAtOnce() {
        long red = variant(LAMP, "Red");
        keeping(List.of(red), () -> {
            stock.set(red, 1);
            var first = new Browser();
            var second = new Browser();
            first.put(red, 1);
            second.put(red, 1);
            var secondPhone = phone();
            var secondForm = form(second.cart(), secondPhone);

            assertThat(read(first.place(form(first.cart(), phone()))).get("status").asString()).isEqualTo("WAITING");
            refusedAt(second.place(secondForm), "cart",
                    QUICKER + "Reading lamp, warm light, Red has just sold out. " + LOOK_AGAIN);
            assertThat(orderTexts(secondPhone)).isEmpty();

            // the lamp is held for the first shopper, so their cart still has it; the second one sees it sold out
            assertThat(first.cart().get("lines").get(0).get("stand").asString()).isEqualTo("OK");
            assertThat(read(first.checkout(null)).get("cart").get("lines").get(0).get("stand").asString())
                    .isEqualTo("OK");
            assertThat(second.cart().get("lines").get(0).get("stand").asString()).isEqualTo("SOLD_OUT");
        });
    }

    @Test
    void atTheVerySameMomentOneGetsTheLastOneAndTheOtherIsTold() {
        long red = variant(LAMP, "Red");
        keeping(List.of(red), () -> {
            stock.set(red, 1);
            var a = new Browser();
            var b = new Browser();
            a.put(red, 1);
            b.put(red, 1);
            var aForm = form(a.cart(), phone());
            var bForm = form(b.cart(), phone());

            var answers = atOnce(() -> a.place(aForm), () -> b.place(bForm));
            assertThat(answers).filteredOn(r -> r.getResponse().getStatus() == 200).hasSize(1);
            var told = answers.stream().filter(r -> r.getResponse().getStatus() != 200).findFirst().orElseThrow();
            refusedAt(told, "cart", QUICKER + "Reading lamp, warm light, Red has just sold out. " + LOOK_AGAIN);
            assertThat(left(red)).isZero();
        });
    }

    @Test
    void whenFewerAreLeftTheShopperIsToldHowMany() {
        long red = variant(LAMP, "Red");
        keeping(List.of(red), () -> {
            stock.set(red, 2);
            var a = new Browser();
            var b = new Browser();
            a.put(red, 1);
            b.put(red, 2);
            var bForm = form(b.cart(), phone());
            read(a.place(form(a.cart(), phone())));
            refusedAt(b.place(bForm), "cart",
                    QUICKER + "only 1 of Reading lamp, warm light, Red is left now. " + LOOK_AGAIN);
        });
    }

    @Test
    void aChangedTotalOrCartIsLookedAtAgain() {
        long mug = variant(MUG, null);
        long umbrella = variant(UMBRELLA, null);
        keeping(List.of(mug, umbrella), () -> {
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var cart = browser.cart();
            try {
                prices.set(mug, new BigDecimal("199.00"));
                refusedAt(browser.place(form(cart, phone)), "total",
                        "The total is ₹248 now. Please look at it again before you place the order.");
            } finally {
                prices.set(mug, new BigDecimal("249.00"));
            }

            browser.put(mug, 2);
            refusedAt(browser.place(form(cart, phone)), "cart",
                    "Your cart changed in the meantime. Please look at it again.");

            browser.put(umbrella, 9);
            refusedAt(browser.place(form(browser.cart(), phone)), "total",
                    "Cash orders go up to ₹5,000. Take something out, or save it for later.");

            // nothing was placed, held or sent
            assertThat(orderTexts(phone)).isEmpty();
            assertThat(jdbc.sql("select count(*) from orders where phone = :p").param("p", "+91" + phone)
                    .query(Integer.class).single()).isZero();
        });
    }

    @Test
    void whatIsMissingOrWrongIsSaidAtItsPlace() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var cart = browser.cart();

            // the PIN code is checked first, before the rest is typed
            refusedAt(browser.checkout("411001"), "pin", "We do not deliver to 411001 yet.");
            refusedAt(browser.checkout("12"), "pin", "A PIN code has 6 digits.");

            refusedAt(browser.place(with(form(cart, phone), "key", null)), "key", "An order has a key of its own.");
            refusedAt(browser.place(with(form(cart, phone), "phone", "12345")), "phone",
                    "Type a 10-digit mobile number, such as 98765 43210.");
            refusedAt(browser.place(with(form(cart, phone), "phone", "")), "phone",
                    "Type a 10-digit mobile number, such as 98765 43210.");
            refusedAt(browser.place(with(form(cart, phone), "name", " ​ ")), "name",
                    "Please write the name of the person who takes the parcel.");
            refusedAt(browser.place(with(form(cart, phone), "house", "x".repeat(201))), "house",
                    "Please keep this under 200 letters.");
            refusedAt(browser.place(with(form(cart, phone), "city", null)), "city", "Please write the town or city.");
            refusedAt(browser.place(with(form(cart, phone), "state", "Narnia")), "state", "Please choose the state.");
            refusedAt(browser.place(with(form(cart, phone), "pin", "411001")), "pin", "We do not deliver to 411001 yet.");
            refusedAt(browser.place(with(form(cart, phone), "pin", "12")), "pin", "A PIN code has 6 digits.");
            assertThat(orderTexts(phone)).isEmpty();

            // the state may be typed in small letters, and the street left out
            var placed = read(browser.place(with(with(form(cart, phone), "state", " karnataka "), "area", null)));
            assertThat(placed.get("status").asString()).isEqualTo("WAITING");
            var address = read(browser.order(placed.get("number").asString())).get("address");
            assertThat(address.get("state").asString()).isEqualTo("Karnataka");
            assertThat(address.get("area").asString()).isEmpty();
            assertThat(orderTexts(phone)).hasSize(1);
        });
    }

    @Test
    void anOrderThatIsNotConfirmedInTimeLapsesAndItsThingsCanBeBoughtAgain() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var number = read(browser.place(form(browser.cart(), phone))).get("number").asString();
            assertThat(left(mug)).isEqualTo(before - 1);

            jdbc.sql("update orders set until = now() - interval '1 second' where number = :n")
                    .param("n", digits(number)).update();
            // too late, even before it lapsed
            refusedAt(browser.confirm(number, orderCode(phone)), "code", Orders.LATE);
            orders.lapse();
            assertThat(left(mug)).isEqualTo(before);

            var order = read(browser.order(number));
            assertThat(order.get("status").asString()).isEqualTo("LAPSED");
            assertThat(order.has("until")).isFalse();
            refusedAt(browser.confirm(number, orderCode(phone)), "code", Orders.LATE);
            refusedAt(browser.code(number), "code", Orders.LATE);
            assertThat(orderTexts(phone)).hasSize(1);
            assertThat(jdbc.sql("select p.status from payment p join orders o on o.id = p.order_id where o.number = :n")
                    .param("n", digits(number)).query(String.class).single()).isEqualTo("void");
            // it is still in the cart, to order again
            assertThat(browser.cart().get("lines").get(0).get("stand").asString()).isEqualTo("OK");
        });
    }

    /** An order that was never confirmed goes 30 days after it was placed, as the privacy page says. */
    @Test
    void anOrderThatWasNeverConfirmedGoesAfter30Days() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            var numbers = new ArrayList<Long>();
            for (var ago : List.of("31 days", "29 days")) {
                var browser = new Browser();
                browser.put(mug, 1);
                long number = digits(read(browser.place(form(browser.cart(), phone()))).get("number").asString());
                jdbc.sql("update orders set until = now() - interval '1 second' where number = :n")
                        .param("n", number).update();
                while (orders.lapse() > 0) {
                    // until none waits
                }
                jdbc.sql("update orders set placed_at = now() - cast(:ago as interval) where number = :n")
                        .param("ago", ago).param("n", number).update();
                numbers.add(number);
            }

            assertThat(orders.tidy()).isPositive();

            assertThat(jdbc.sql("select number from orders where number in (:n)").param("n", numbers)
                    .query(Long.class).list()).containsExactly(numbers.get(1));
        });
    }

    @Test
    void placingAgainReplacesTheOrderThatWaits() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var first = read(browser.place(form(browser.cart(), phone))).get("number").asString();

            // the cart page counts what the waiting order holds as the shopper's own
            var cart = browser.put(mug, 2);
            assertThat(cart.get("lines").get(0).get("stand").asString()).isEqualTo("OK");
            var second = read(browser.place(form(cart, phone)));
            assertThat(second.get("number").asString()).isNotEqualTo(first);
            // what the first one held went into the second
            assertThat(left(mug)).isEqualTo(before - 2);
            assertThat(read(browser.order(first)).get("status").asString()).isEqualTo("LAPSED");

            // no second text so soon: the code of the first one confirms this one
            assertThat(orderTexts(phone)).hasSize(1);
            assertThat(second.get("again").asInt()).isPositive();
            assertThat(read(browser.confirm(second.get("number").asString(), orderCode(phone))).get("status").asString())
                    .isEqualTo("CONFIRMED");
        });
    }

    @Test
    void aPhoneHasOneOrderThatWaitsWhicheverCartPlacedIt() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var first = read(browser.place(form(browser.cart(), phone))).get("number").asString();
            // where it was placed from is kept while it waits, as hashes that cannot be read back
            assertThat(where(first)).doesNotContainNull();

            // the same number from another browser: the newer order is the one that waits, and the older one lets go
            var other = new Browser();
            other.put(mug, 1);
            var second = read(other.place(form(other.cart(), phone))).get("number").asString();
            assertThat(read(browser.order(first)).get("status").asString()).isEqualTo("LAPSED");
            assertThat(where(first)).containsOnlyNulls();
            assertThat(left(mug)).isEqualTo(before - 1);

            // the code that came for the first one confirms it, and then where it came from is gone
            assertThat(orderTexts(phone)).hasSize(1);
            assertThat(read(other.confirm(second, orderCode(phone))).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(where(second)).containsOnlyNulls();
        });
    }

    /**
     * A network has three orders that wait for their code, and the networks around it ten, so that nobody can hold
     * the things of the shop with orders that are never confirmed. All the test does is undone.
     */
    @Test
    @Transactional
    void aNetworkHasAFewOrdersThatWaitForTheirCode() {
        // without the codes of the other tests, which could make the shop busy
        jdbc.sql("delete from phone_code").update();
        long mug = variant(MUG, null);
        stock.set(mug, 100);
        var home = "198.18.7.1";
        var phone = phone();
        var browser = new Browser(home);
        browser.put(mug, 1);
        var number = read(browser.place(form(browser.cart(), phone))).get("number").asString();
        read(placeFrom(home, mug));
        read(placeFrom(home, mug));
        refused(placeFrom(home, mug), MANY_WAITING);

        // a confirmed order waits no more
        read(browser.confirm(number, orderCode(phone)));
        read(placeFrom(home, mug));
        refused(placeFrom(home, mug), MANY_WAITING);

        // the networks next to it count together: with ten waiting, one more is held up
        for (int i = 0; i < 3; i++) {
            read(placeFrom("198.18.7.2", mug));
            read(placeFrom("198.18.7.3", mug));
        }
        read(placeFrom("198.18.7.4", mug));
        refused(placeFrom("198.18.7.5", mug), MANY_WAITING);
        // the ones further along are not
        read(placeFrom("198.18.8.1", mug));
        // and the laptop places as many as its tests need
        for (int i = 0; i < 4; i++) {
            read(placeFrom("127.0.0.1", mug));
        }
    }

    @Test
    void anotherCodeIsSentOnlyWhenAskedForAndAfterTheWait() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            var phone = phone();
            var browser = new Browser();
            browser.put(mug, 1);
            var number = read(browser.place(form(browser.cart(), phone))).get("number").asString();

            var soon = read(browser.code(number));
            assertThat(soon.get("status").asString()).isEqualTo("WAITING");
            assertThat(soon.get("again").asInt()).isBetween(1, 30);
            assertThat(orderTexts(phone)).hasSize(1);

            jdbc.sql("update phone_code set sent_at = sent_at - interval '1 minute' where phone = :p")
                    .param("p", "+91" + phone).update();
            var sent = read(browser.code(number));
            assertThat(orderTexts(phone)).hasSize(2);
            assertThat(sent.get("again").asInt()).isBetween(31, 60);

            // the newest code confirms it, and a confirmed order gets no more texts
            assertThat(read(browser.confirm(number, orderCode(phone))).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(read(browser.code(number)).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(orderTexts(phone)).hasSize(2);

            // a request that is not JSON is turned away unread, so no other website can send texts
            assertThat(browser.send(mvc.post().uri("/api/shop/orders/" + number + "/code")))
                    .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        });
    }

    @Test
    void aShopperWhoSignedInNeedsNoCode() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            var phone = phone();
            var browser = new Browser();
            browser.signIn(phone);
            browser.put(mug, 1);
            var page = read(browser.checkout(null));
            assertThat(page.get("phone").asString()).isEqualTo(shown(phone));
            assertThat(page.has("address")).isFalse();

            // without a number typed, the account's own counts
            var placed = read(browser.place(with(form(browser.cart(), phone), "phone", null)));
            assertThat(placed.get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(placed.get("again").asInt()).isZero();
            assertThat(orderTexts(phone)).isEmpty();
            assertThat(browser.cart().get("lines")).isEmpty();
            assertThat(jdbc.sql("select c.phone from orders o join customer c on c.id = o.customer_id where o.number = :n")
                    .param("n", digits(placed.get("number").asString())).query(String.class).single())
                    .isEqualTo("+91" + phone);

            // the next checkout starts from that address
            var next = read(browser.checkout(null));
            assertThat(next.get("address").get("house").asString()).isEqualTo(ADDRESS.get("house"));
            assertThat(next.get("address").get("pin").asString()).isEqualTo("560001");

            // an order for another number, such as a gift, is confirmed with the code sent to that number
            var friend = phone();
            browser.put(mug, 1);
            var gift = read(browser.place(form(browser.cart(), friend)));
            assertThat(gift.get("status").asString()).isEqualTo("WAITING");
            assertThat(orderTexts(friend)).hasSize(1);
            assertThat(orderTexts(phone)).isEmpty();

            // the account sees its orders from its other browsers too
            var laptop = new Browser();
            laptop.signIn(phone);
            assertThat(read(laptop.order(gift.get("number").asString())).get("status").asString()).isEqualTo("WAITING");
        });
    }

    @Test
    void aCodeToSignInAndACodeToConfirmAnOrderDoNotStandInForEachOther() {
        long mug = variant(MUG, null);
        keeping(List.of(mug), () -> {
            var phone = phone();
            var guest = new Browser();
            guest.put(mug, 1);
            var number = read(guest.place(form(guest.cart(), phone))).get("number").asString();
            var forOrder = orderCode(phone);

            var other = new Browser();
            read(other.post("/api/shop/sign-in/code", Map.of("phone", phone)));
            var forSignIn = signInCode(phone);
            refused(other.post("/api/shop/sign-in", Map.of("phone", phone, "code", forOrder)), NOT_RIGHT);
            refused(guest.confirm(number, forSignIn), NOT_RIGHT);

            assertThat(read(guest.confirm(number, forOrder)).get("status").asString()).isEqualTo("CONFIRMED");
            read(other.post("/api/shop/sign-in", Map.of("phone", phone, "code", forSignIn)));
        });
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

    private static Map<String, @Nullable Object> with(Map<String, @Nullable Object> form, String field,
            @Nullable Object value) {
        form.put(field, value);
        return form;
    }

    /** Runs these at the very same moment, each on a thread of its own, and gives their answers in the same order. */
    @SafeVarargs
    private static List<MvcTestResult> atOnce(Callable<MvcTestResult>... requests) {
        var start = new CyclicBarrier(requests.length);
        var pool = Executors.newFixedThreadPool(requests.length);
        try {
            var waiting = new ArrayList<java.util.concurrent.Future<MvcTestResult>>();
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

    /** Places an order of one thing for a number of its own, from a new browser at this address. */
    private MvcTestResult placeFrom(String address, long variant) {
        var browser = new Browser(address);
        browser.put(variant, 1);
        return browser.place(form(browser.cart(), phone()));
    }

    /** Where an order was placed from, as the shop keeps it while it waits: its network and the ones around it. */
    private List<@Nullable String> where(String number) {
        return jdbc.sql("select asker, wide from orders where number = :n")
                .param("n", digits(number))
                .query((rs, n) -> Arrays.asList(rs.getString("asker"), rs.getString("wide")))
                .single();
    }

    /**
     * A browser of its own, on the laptop unless it is given another address: it sends the cookies it was given,
     * keeps those it gets, and drops those it is told to forget. Two of its requests may go at once.
     */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());
        private final String address;

        Browser() {
            this("127.0.0.1");
        }

        /** A browser whose requests come from this address, as the server in front of the shop says it. */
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

        /** Asks for a sign-in code, reads it from the test inbox and signs in with it. */
        void signIn(String phone) {
            read(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", signInCode(phone))));
        }

        /** Sets how many of a thing are in the cart, and gives the cart. */
        JsonNode put(long variant, int quantity) {
            return read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        JsonNode cart() {
            return read(send(mvc.get().uri("/api/shop/cart")));
        }

        MvcTestResult checkout(@Nullable String pin) {
            var request = mvc.get().uri("/api/shop/checkout");
            return send(pin == null ? request : request.param("pin", pin));
        }

        MvcTestResult place(Map<String, @Nullable Object> form) {
            return post("/api/shop/orders", form);
        }

        MvcTestResult code(String number) {
            return post("/api/shop/orders/" + number + "/code", Map.of());
        }

        MvcTestResult confirm(String number, String code) {
            return post("/api/shop/orders/" + number + "/confirm", Map.of("code", code));
        }

        MvcTestResult order(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }

    /** The newest code to confirm an order in the test inbox of a phone. */
    private String orderCode(String phone) {
        return newest(ORDER_CODE, phone);
    }

    /** The newest sign-in code in the test inbox of a phone. */
    private String signInCode(String phone) {
        return newest(SIGN_IN_CODE, phone);
    }

    private String newest(Pattern code, String phone) {
        return inbox(phone).stream().map(code::matcher).filter(Matcher::matches).findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** The codes to confirm an order that came to a phone. */
    private List<String> orderTexts(String phone) {
        return inbox(phone).stream().filter(body -> ORDER_CODE.matcher(body).matches()).toList();
    }

    /** The texts of a phone, newest first. */
    private List<String> inbox(String phone) {
        var texts = read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts");
        return texts.valueStream().map(text -> text.get("body").asString()).toList();
    }

    /** Another code of six digits. */
    private static String wrong(String code) {
        return "%06d".formatted((Integer.parseInt(code) + 1) % 1_000_000);
    }

    /** A number of its own for each test: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** As the shop shows a number: +91 98765 43210. */
    private static String shown(String phone) {
        return "+91 " + phone.substring(0, 5) + " " + phone.substring(5);
    }

    /** An order number as it is kept: 123-456-789 is 123456789. */
    private static long digits(String number) {
        return Long.parseLong(number.replace("-", ""));
    }

    /** The kind of a product in a colour; without a colour, the first one. */
    private long variant(String slug, @Nullable String colour) {
        for (var choice : read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices")) {
            if (colour == null || choice.get("colour").asString().equals(colour)) {
                return choice.get("id").asLong();
            }
        }
        throw new AssertionError("There is no " + colour + " " + slug + ".");
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static void refused(MvcTestResult answer, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(message);
    }

    /** Refused, with the message at the field it is about. */
    private void refusedAt(MvcTestResult answer, String field, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var fields = json.readTree(answer.getResponse().getContentAsByteArray()).get("fields");
        assertThat(fields.get(field).asString()).isEqualTo(message);
    }
}
