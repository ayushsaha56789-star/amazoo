package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.platform.Rupees;
import app.shop.staff.Role;
import app.shop.stock.Stock;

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
 * The cash of the parcels. The courier pays what it collected at the door into the bank, with a list of the parcels it
 * is for, and each parcel's cash is matched with that list. Cash that is late, short or too much stays on the "missing"
 * list until who looks after the money closes the difference, with the reason. For every parcel, and for all of them:
 * expected = received + settled + still open.
 */
@ShopTest
class CashTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH);
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Ravi Kumar", "house", "House 4, Hill Road",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");
    private static final String LIST_HELP = " Please write one parcel a line: its tracking or order number, then its"
            + " cash, such as: SR1234567890 1249";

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

    @Test
    void aPaymentIsMatchedWithItsParcelsAndWhatCameShortIsPaidLaterOrClosedWithAReason() {
        long mug = mug();
        keeping(mug, () -> {
            var shopper = new Browser();
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            var money = owner.with(Role.MONEY);
            var full = shopper.buy(mug, 1, phone());
            var later = shopper.buy(mug, 1, phone());
            var closed = shopper.buy(mug, 1, phone());
            var waiting = shopper.buy(mug, 1, phone());
            var tracking = new LinkedHashMap<String, String>();
            for (var n : List.of(full, later, closed, waiting)) {
                tracking.put(n, deliver(packer, n));
            }
            // the same mug each time, so the same cash
            var cash = expected(full);

            // delivered and not paid yet: it waits for the courier, and is not missing
            var row = parcel(money, waiting);
            assertThat(row.get("state").asString()).isEqualTo("WAITING");
            assertThat(row.get("expected").asString()).isEqualTo(Rupees.of(cash));
            assertThat(row.get("received").asString()).isEqualTo("₹0");
            assertThat(row.get("open").asString()).isEqualTo(Rupees.of(cash));
            assertThat(row.get("tooMuch").asBoolean()).isFalse();
            assertThat(row.get("tracking").asString()).isEqualTo(tracking.get(waiting));
            assertThat(row.get("courier").asString()).isEqualTo("Shiprocket");
            assertThat(numbers(money.get("/cash?q=" + waiting))).doesNotContain(waiting);

            // the courier pays three, one in full and two short, named by the courier's number or the order's
            var utr = utr();
            var amount = cash.multiply(BigDecimal.valueOf(3)).subtract(new BigDecimal("130.50"));
            var list = String.join("\n",
                    tracking.get(full).toLowerCase(Locale.ROOT) + "\t" + cash.toPlainString(),
                    "",
                    later + ", Rs. " + Rupees.of(cash.subtract(BigDecimal.valueOf(100))).substring(1),
                    "  " + tracking.get(closed) + " ₹" + cash.subtract(new BigDecimal("30.50")).toPlainString() + "/-  ");
            var recorded = money.post("/cash/payments", payment(" " + utr.toLowerCase(Locale.ROOT) + " ", Rupees.of(amount),
                    list));
            assertThat(recorded.get("said").asString()).isEqualTo("Written down: " + Rupees.of(amount) + " for 3 parcels. "
                    + "1 is settled, and 2 are on the Missing list: what came for them is not what was expected.");
            var paid = recorded.get("payment");
            assertThat(paid.get("courier").asString()).isEqualTo("Shiprocket");
            assertThat(paid.get("reference").asString()).isEqualTo(utr);
            assertThat(paid.get("paidOn").asString()).isEqualTo(LocalDate.now(INDIA).toString());
            assertThat(paid.get("amount").asString()).isEqualTo(Rupees.of(amount));
            assertThat(paid.get("madeBy").asString()).isNotBlank();
            assertThat(Admin.each(paid.get("parcels")).map(p -> p.get("number").asString()))
                    .containsExactlyInAnyOrder(full, later, closed);

            assertThat(parcel(money, full).get("state").asString()).isEqualTo("DONE");
            assertThat(parcel(money, full).get("open").asString()).isEqualTo("₹0");
            var short100 = parcel(money, later);
            assertThat(short100.get("state").asString()).isEqualTo("MISSING");
            assertThat(short100.get("received").asString()).isEqualTo(Rupees.of(cash.subtract(BigDecimal.valueOf(100))));
            assertThat(short100.get("open").asString()).isEqualTo("₹100");
            assertThat(parcel(money, closed).get("open").asString()).isEqualTo("₹30.50");
            assertThat(parcel(money, waiting).get("state").asString()).isEqualTo("WAITING");

            // the same payment twice is refused, with what it was
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, Rupees.of(amount), list), "reference"))
                    .isEqualTo("This reference is written down already: " + Rupees.of(amount) + " from Shiprocket, paid on "
                            + LocalDate.now(INDIA).format(DAY) + ".");

            // the rest comes with the next payment
            var rest = money.post("/cash/payments", payment(utr(), "100", later + " 100"));
            assertThat(rest.get("said").asString()).isEqualTo("Written down: ₹100 for 1 parcel. The cash of it is settled.");
            assertThat(parcel(money, later).get("state").asString()).isEqualTo("DONE");
            assertThat(parcel(money, later).get("received").asString()).isEqualTo(Rupees.of(cash));

            // what will not come is closed by who looks after the money, with why, once
            var reason = "The courier  kept it for a damaged box; agreed by phone.";
            var settled = money.post("/cash/parcels/" + closed + "/close", Map.of("reason", reason));
            assertThat(settled.get("said").asString())
                    .isEqualTo("Closed: ₹30.50 of order " + closed + " will not come from the courier.");
            assertThat(settled.get("parcel").get("state").asString()).isEqualTo("DONE");
            assertThat(settled.get("parcel").get("settled").asString()).isEqualTo("₹30.50");
            assertThat(settled.get("parcel").get("open").asString()).isEqualTo("₹0");
            assertThat(money.refused(HttpMethod.POST, "/cash/parcels/" + closed + "/close", Map.of("reason", reason),
                    "reason")).isEqualTo("Nothing is open on order " + closed + ": all of its cash is settled.");
            assertThat(money.refused(HttpMethod.POST, "/cash/parcels/" + waiting + "/close", Map.of("reason", "  "),
                    "reason")).isEqualTo("Please write why.");

            // an order that was not delivered has no cash to match
            var undelivered = shopper.buy(mug, 1, phone());
            assertThat(money.send(HttpMethod.POST, "/cash/parcels/" + undelivered + "/close", Map.of("reason", "Lost")))
                    .hasStatus(HttpStatus.NOT_FOUND);

            // each step is in the log; the payments list has both, the latest first
            assertThat(sentences(owner, "cash", paid.get("id").asLong())).containsExactly("Wrote down " + Rupees.of(amount)
                    + " from Shiprocket, paid on " + LocalDate.now(INDIA).format(DAY) + " with the reference " + utr
                    + ", for 3 parcels.");
            assertThat(sentences(owner, "order", id(closed))).contains("Closed ₹30.50 of the cash of order " + closed
                    + " that the courier did not pay: The courier kept it for a damaged box; agreed by phone.");
            var payments = Admin.each(money.get("/cash/payments").get("rows")).map(p -> p.get("reference").asString())
                    .toList();
            assertThat(payments).contains(utr, rest.get("payment").get("reference").asString());
            assertThat(payments.indexOf(rest.get("payment").get("reference").asString())).isLessThan(payments.indexOf(utr));
        });
    }

    @Test
    void aListWithMistakesIsRefusedWithTheLinesThatAreWrongAndNothingIsKept() {
        long mug = mug();
        keeping(mug, () -> {
            var shopper = new Browser();
            var owner = Admin.owner(mvc, json, jdbc);
            var money = owner.with(Role.MONEY);
            var delivered = shopper.buy(mug, 1, phone());
            var tracking = deliver(owner.with(Role.PACKING), delivered);
            var notYet = shopper.buy(mug, 1, phone());
            var cash = expected(delivered);
            var utr = utr();
            var good = tracking + " " + cash.toPlainString();

            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, cash.toPlainString(),
                    "Parcel, cash\n" + good), "parcels")).isEqualTo("Line 1 is not a parcel and its cash." + LIST_HELP);
            var nonsense = String.join("\n", List.of("a", "b", "c", "d", "e", "f"));
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, "100", nonsense), "parcels"))
                    .isEqualTo("Line 1 is not a parcel and its cash. Line 2 is not a parcel and its cash. Line 3 is not a"
                            + " parcel and its cash. Line 4 is not a parcel and its cash. Line 5 is not a parcel and its"
                            + " cash. And 1 more line like these." + LIST_HELP);
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, "100", "\n \n"), "parcels"))
                    .isEqualTo("Please write the parcels of the courier's list, one a line.");

            var wrong = String.join("\n", good, "ZZ00000000 100", notYet + " 100", delivered.replace("-", "") + " 100");
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, "100", wrong), "parcels"))
                    .isEqualTo("Line 2: no order or parcel has the number ZZ00000000. Line 3: order " + notYet
                            + " is not marked delivered yet. Please mark it delivered under Orders first. Line 4: order "
                            + delivered + " is on line 1 too.");
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, cash.add(BigDecimal.ONE)
                    .toPlainString(), good), "amount")).isEqualTo("The parcels add up to " + Rupees.of(cash)
                            + ", and the bank received " + Rupees.of(cash.add(BigDecimal.ONE)) + ". Please check both.");
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment(utr, "12.345", good), "amount"))
                    .isEqualTo("Please write how much came into the bank in rupees, such as 12490 or 12,490.50.");
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", payment("UTR-12", cash.toPlainString(), good),
                    "reference")).startsWith("A bank's reference (UTR) has 6 to 35 letters and digits");

            var tomorrow = with(payment(utr, cash.toPlainString(), good), "paidOn", LocalDate.now(INDIA).plusDays(1).toString());
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", tomorrow, "paidOn"))
                    .isEqualTo("This day has not come yet. Please choose the day the money came into the bank.");
            var longAgo = with(payment(utr, cash.toPlainString(), good), "paidOn", LocalDate.now(INDIA).minusYears(2).toString());
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", longAgo, "paidOn"))
                    .isEqualTo("This day is more than a year ago. Please check the year.");
            var noDay = with(payment(utr, cash.toPlainString(), good), "paidOn", "3 December");
            assertThat(money.refused(HttpMethod.POST, "/cash/payments", noDay, "paidOn"))
                    .isEqualTo("Please choose the day the money came into the bank.");

            // nothing of all that was kept
            assertThat(jdbc.sql("select count(*) from courier_payment where reference = :r").param("r", utr)
                    .query(Integer.class).single()).isZero();
            assertThat(parcel(money, delivered).get("received").asString()).isEqualTo("₹0");
        });
    }

    @Test
    void lateCashIsMissingAndCashPaidTooMuchIsClosedWithItsReason() {
        long mug = mug();
        keeping(mug, () -> {
            var shopper = new Browser();
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            var money = owner.with(Role.MONEY);
            var late = shopper.buy(mug, 1, phone());
            deliver(packer, late);
            var over = shopper.buy(mug, 1, phone());
            var tracking = deliver(packer, over);
            var cash = expected(over);

            // ten days after the delivery, cash that did not come is missing
            jdbc.sql("update order_status_history set at = now() - interval '11 days' where order_id = :id"
                    + " and status = 'delivered'").param("id", id(late)).update();
            var missing = parcel(money, late);
            assertThat(missing.get("state").asString()).isEqualTo("MISSING");
            assertThat(missing.get("received").asString()).isEqualTo("₹0");
            assertThat(numbers(money.get("/cash?state=missing&q=" + late))).contains(late);

            // the courier paid ₹50 too much: missing too, until somebody closes it
            var amount = cash.add(BigDecimal.valueOf(50));
            money.post("/cash/payments", payment(utr(), amount.toPlainString(), tracking + " " + amount.toPlainString()));
            var tooMuch = parcel(money, over);
            assertThat(tooMuch.get("state").asString()).isEqualTo("MISSING");
            assertThat(tooMuch.get("open").asString()).isEqualTo("₹50");
            assertThat(tooMuch.get("tooMuch").asBoolean()).isTrue();
            assertThat(money.get("/cash").get("sums").get("tooMuch").asString()).isNotBlank();

            var settled = money.post("/cash/parcels/" + over + "/close",
                    Map.of("reason", "Paid twice by mistake; kept against the next payment."));
            assertThat(settled.get("said").asString()).isEqualTo("Closed: the ₹50 paid too much for order " + over
                    + " is settled.");
            assertThat(settled.get("parcel").get("state").asString()).isEqualTo("DONE");
            assertThat(settled.get("parcel").get("settled").asString()).isEqualTo("−₹50");
            assertThat(settled.get("parcel").get("tooMuch").asBoolean()).isFalse();
            assertThat(sentences(owner, "order", id(over))).contains("Closed ₹50 that the courier paid too much for order "
                    + over + ": Paid twice by mistake; kept against the next payment.");
        });
    }

    @Test
    void theSumsAddUpAndOnlyWhoLooksAfterTheMoneySeesThem() {
        var owner = Admin.owner(mvc, json, jdbc);
        var money = owner.with(Role.MONEY);
        var page = money.get("/cash");
        var sums = page.get("sums");
        var tooMuch = sums.path("tooMuch").isMissingNode() || sums.path("tooMuch").isNull() ? BigDecimal.ZERO
                : rupees(sums.get("tooMuch").asString());
        assertThat(rupees(sums.get("received").asString()).add(rupees(sums.get("settled").asString()))
                .add(rupees(sums.get("waiting").asString())).add(rupees(sums.get("missing").asString())).subtract(tooMuch))
                .isEqualByComparingTo(rupees(sums.get("expected").asString()));
        assertThat(page.get("total").asInt()).isEqualTo(sums.get("missingCount").asInt());
        assertThat(money.get("/cash?state=done").get("total").asInt()).isEqualTo(sums.get("doneCount").asInt());
        assertThat(money.refused(HttpMethod.GET, "/cash?state=lost", null, "state")).isEqualTo("There is no such list.");

        // who packs, and who looks after products, see none of it; somebody signed out is asked to sign in
        for (var path : List.of("/cash", "/cash/payments")) {
            assertThat(owner.with(Role.PACKING).send(HttpMethod.GET, path, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.GET, path, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.nobody().send(HttpMethod.GET, path, null)).hasStatus(HttpStatus.UNAUTHORIZED);
            assertThat(owner.send(HttpMethod.GET, path, null)).hasStatusOk();
        }
        assertThat(owner.with(Role.PACKING).send(HttpMethod.POST, "/cash/payments", payment(utr(), "100", "SR1 100")))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(money.sendWithoutToken(HttpMethod.POST, "/cash/payments", payment(utr(), "100", "SR1 100")))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    /** Packed, handed to the courier with a parcel number of its own, out and delivered. Says the parcel number. */
    private static String deliver(Admin packer, String number) {
        var tracking = "SR" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
        var path = "/orders/" + number;
        packer.post(path + "/packed", Map.of());
        packer.post(path + "/shipped", Map.of("courier", "Shiprocket", "tracking", tracking));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
        return tracking;
    }

    /** A payment of Shiprocket as it is typed: the amount as written in the bank's statement, and the courier's list. */
    private static Map<String, Object> payment(String reference, String amount, String parcels) {
        var form = new LinkedHashMap<String, Object>();
        form.put("courier", " Shiprocket ");
        form.put("reference", reference);
        form.put("paidOn", LocalDate.now(INDIA).toString());
        form.put("amount", amount);
        form.put("parcels", parcels);
        return form;
    }

    private static Map<String, Object> with(Map<String, Object> form, String field, Object value) {
        form.put(field, value);
        return form;
    }

    /** The parcel of this order on whichever list it is. */
    private static JsonNode parcel(Admin money, String number) {
        for (var state : List.of("missing", "waiting", "done")) {
            var found = Admin.each(money.get("/cash?state=" + state + "&q=" + number).get("rows"))
                    .filter(r -> r.get("number").asString().equals(number)).findFirst();
            if (found.isPresent()) {
                return found.get();
            }
        }
        throw new AssertionError("The parcel of order " + number + " is on no list.");
    }

    private static List<String> numbers(JsonNode list) {
        return Admin.each(list.get("rows")).map(r -> r.get("number").asString()).toList();
    }

    private static List<String> sentences(Admin owner, String subject, long id) {
        return Admin.each(owner.get("/log?subject=" + subject + "&id=" + id)).map(e -> e.get("sentence").asString())
                .toList();
    }

    /** "₹1,249.50" and "−₹50" as numbers. */
    private static BigDecimal rupees(String shown) {
        return new BigDecimal(shown.replace("−", "-").replace("₹", "").replace(",", ""));
    }

    private static String utr() {
        return "UTR" + ThreadLocalRandom.current().nextLong(100_000_000_000L, 999_999_999_999L);
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** The cash the courier collects for this order at the door. */
    private BigDecimal expected(String number) {
        return jdbc.sql("select amount from payment where order_id = :id").param("id", id(number))
                .query(BigDecimal.class).single();
    }

    private long id(String number) {
        return jdbc.sql("select id from orders where number = :n").param("n", Orders.number(number).orElseThrow())
                .query(Long.class).single();
    }

    /** The texts that came to a phone, newest first. */
    private List<String> texts(String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray()).get("texts").valueStream()
                .map(t -> t.get("body").asString()).toList();
    }

    private void keeping(long variant, Runnable test) {
        var before = stock.left(List.of(variant));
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

    private JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }

    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : List.copyOf(cookies.values())) {
                request = request.cookie(cookie);
            }
            var answer = request.exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                if (cookie.getMaxAge() == 0) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie);
                }
            }
            return answer;
        }

        String buy(long variant, int quantity, String phone) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            var placed = read(post("/api/shop/orders", form));
            if (!placed.has("number")) {
                throw new AssertionError("The order was not placed: " + placed);
            }
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                var code = texts(phone).stream().map(ORDER_CODE::matcher).filter(Matcher::matches).findFirst()
                        .map(m -> m.group(1)).orElseThrow();
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code)));
            }
            return number;
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }
}
