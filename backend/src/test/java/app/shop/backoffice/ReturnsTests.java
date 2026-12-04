package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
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
 * Returns. Within 7 days of the delivery a shopper sends things back without writing to anyone: they choose what, may
 * say why, and say where the money goes before they confirm. The shop has the parcel collected, takes it back or
 * refuses it with a reason, and sends the money. The shopper gets a text at each step; where the money goes is shown
 * masked everywhere, whole only to who sends it, and not kept once the return is over.
 */
@ShopTest
class ReturnsTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");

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
    void aMugGoesBackAndItsMoneyIsSentWithATextAtEachStep() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 2, phone);
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            deliver(packer, number);
            var path = "/returns/" + number;

            // a guest's browser may be one that others use too: only the account of the order says where money goes
            assertThat(shopper.read(shopper.page(number)).get("canReturn").asBoolean()).isTrue();
            assertThat(shopper.refused(giveBack(number), upi(1, "asha.rao@okaxis"), "signIn"))
                    .startsWith("Please sign in with the number of this order first.");
            assertThat(returns(number)).isZero();
            shopper.signIn(phone);

            var page = shopper.read(shopper.page(number));
            assertThat(page.get("canReturn").asBoolean()).isTrue();
            assertThat(none(page.path("returning"))).isTrue();
            assertThat(page.get("returnBy").asString()).isEqualTo(LocalDate.now(INDIA).plusDays(7).toString());
            var each = new BigDecimal(page.get("lines").get(0).get("each").asString());

            var ask = upi(1, "Asha.Rao@OKAXIS ");
            var asked = shopper.read(shopper.post(giveBack(number), ask));
            var note = asked.get("returning");
            assertThat(note.get("step").asString()).isEqualTo("ASKED");
            assertThat(note.get("sentTo").asString()).isEqualTo("UPI ID as***@okaxis");
            assertThat(new BigDecimal(note.get("money").asString())).isEqualByComparingTo(each);
            assertThat(note.get("reason").asString()).isEqualTo("DAMAGED");
            assertThat(note.get("canWithdraw").asBoolean()).isTrue();
            assertThat(asked.get("canReturn").asBoolean()).isFalse();
            assertThat(texts(phone).getFirst()).contains("we have your return of order " + number + ": 1 thing.")
                    .contains("we send " + sms(Rupees.of(each)) + " to your UPI ID as***@okaxis.");

            // sent twice, it is one return and one text
            int sent = texts(phone).size();
            assertThat(shopper.read(shopper.post(giveBack(number), ask)).get("returning").get("step").asString())
                    .isEqualTo("ASKED");
            assertThat(texts(phone)).hasSize(sent);
            assertThat(returns(number)).isOne();
            assertThat(shopper.refused(giveBack(number), upi(2, "asha.rao@okaxis"), "step"))
                    .isEqualTo("This order has a return already.");

            // it is in the list of what to collect, and it cannot be taken back before a courier collects it
            var row = packer.get("/returns?step=asked&q=" + number).get("rows").get(0);
            assertThat(row.get("number").asString()).isEqualTo(number);
            assertThat(row.get("things").asInt()).isOne();
            assertThat(row.get("money").asString()).isEqualTo(Rupees.of(each));
            assertThat(packer.refused(HttpMethod.POST, path + "/received", Map.of("deliveryBack", false), "step"))
                    .isEqualTo("Please arrange the pickup first.");

            var tracking = tracking();
            var collecting = packer.post(path + "/pickup", Map.of("courier", " Shiprocket ", "tracking", tracking));
            assertThat(collecting.get("step").asString()).isEqualTo("COLLECTING");
            assertThat(collecting.get("pickup").get("courier").asString()).isEqualTo("Shiprocket");
            assertThat(texts(phone).getFirst()).contains("Shiprocket comes to collect your return of order " + number
                    + ", parcel number " + tracking + ". Please have the things ready in their box.");

            // now the shopper may not stop it, and is told why
            assertThat(shopper.refused(giveBack(number) + "/withdraw", Map.of(), "step"))
                    .isEqualTo("A courier is on the way to collect it, so the return cannot be stopped now.");

            // back with us and fine: the mug is on the shelf again, once
            int before = left(mug);
            var received = packer.post(path + "/received", Map.of("deliveryBack", false));
            assertThat(received.get("step").asString()).isEqualTo("RECEIVED");
            assertThat(received.get("back").asString()).isEqualTo(Rupees.of(each));
            assertThat(left(mug)).isEqualTo(before + 1);
            assertThat(texts(phone).getFirst()).contains("your return of order " + number + " is back with us and fine. "
                    + "We send " + sms(Rupees.of(each)) + " to your UPI ID as***@okaxis soon");
            packer.post(path + "/received", Map.of("deliveryBack", false));
            assertThat(left(mug)).isEqualTo(before + 1);

            // who packs neither sees where the money goes nor sends it
            assertThat(packer.send(HttpMethod.POST, path + "/details", Map.of())).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(packer.send(HttpMethod.POST, path + "/refunded", Map.of("reference", "UTR123456")))
                    .hasStatus(HttpStatus.FORBIDDEN);

            var money = owner.with(Role.MONEY);
            var details = money.post(path + "/details", Map.of());
            assertThat(details.get("to").asString()).isEqualTo("UPI");
            assertThat(details.get("upi").asString()).isEqualTo("asha.rao@okaxis");
            assertThat(details.get("back").asString()).isEqualTo(Rupees.of(each));

            var utr = utr();
            var refunded = money.post(path + "/refunded", Map.of("reference", " " + utr.toLowerCase() + " "));
            assertThat(refunded.get("step").asString()).isEqualTo("REFUNDED");
            assertThat(refunded.get("reference").asString()).isEqualTo(utr);
            assertThat(refunded.get("refundedBy").asString()).isNotBlank();
            assertThat(texts(phone).getFirst()).contains("we sent " + sms(Rupees.of(each))
                    + " to your UPI ID as***@okaxis for your return of order " + number + ". The bank's reference is "
                    + utr + ".");

            // the whole UPI ID is not kept any more, and the same press again changes nothing
            assertThat(kept(number)).isZero();
            assertThat(money.refused(HttpMethod.POST, path + "/details", Map.of(), "step")).isEqualTo(
                    "This return is closed, so where its money went is not kept any more: it was the UPI ID as***@okaxis.");
            assertThat(money.post(path + "/refunded", Map.of("reference", utr)).get("step").asString())
                    .isEqualTo("REFUNDED");
            assertThat(money.refused(HttpMethod.POST, path + "/refunded", Map.of("reference", utr()), "reference"))
                    .isEqualTo("The money for this return was sent already, with the reference " + utr + ".");

            var done = shopper.read(shopper.page(number));
            assertThat(done.get("canReturn").asBoolean()).isFalse();
            assertThat(done.get("returning").get("step").asString()).isEqualTo("REFUNDED");
            assertThat(done.get("returning").get("reference").asString()).isEqualTo(utr);
            assertThat(done.get("returning").get("canWithdraw").asBoolean()).isFalse();
            assertThat(Admin.each(done.get("returning").get("track")).allMatch(s -> s.get("done").asBoolean())).isTrue();

            // each step that moved it is in the log once, and nothing anywhere has the whole UPI ID
            var log = Admin.each(owner.get("/log?subject=order&id=" + id(number))).map(e -> e.get("sentence").asString())
                    .toList();
            assertThat(log).contains(
                    "Asked Shiprocket to collect the return of order " + number + ", parcel number " + tracking + ".",
                    "Took back the return of order " + number + ": 1 thing is back on the shelf.",
                    "Looked at where the money of the return of order " + number + " goes: the UPI ID as***@okaxis.",
                    "Sent " + Rupees.of(each) + " to the UPI ID as***@okaxis for the return of order " + number
                            + ", with the reference " + utr + ".");
            assertThat(log).noneMatch(s -> s.contains("asha.rao"));
            assertThat(texts(phone)).noneMatch(s -> s.contains("asha.rao"));
        });
    }

    @Test
    void theShopperStopsItBeforeThePickupAndTheBankAccountIsNotKept() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 1, phone);
            deliver(Admin.owner(mvc, json, jdbc).with(Role.PACKING), number);
            shopper.signIn(phone);

            var asked = shopper.read(shopper.post(giveBack(number),
                    bank("1234 5678 9012", "123456789012", " sbin0001234", "  Asha   Rao ")));
            assertThat(asked.get("returning").get("sentTo").asString()).isEqualTo("bank account ending 9012");
            assertThat(jdbc.sql("select account || ' ' || ifsc || ' ' || holder from return_request where order_id = :id")
                    .param("id", id(number)).query(String.class).single()).isEqualTo("123456789012 SBIN0001234 Asha Rao");

            var stopped = shopper.read(shopper.post(giveBack(number) + "/withdraw", Map.of()));
            assertThat(none(stopped.path("returning"))).isTrue();
            assertThat(stopped.get("canReturn").asBoolean()).isTrue();
            assertThat(texts(phone).getFirst())
                    .contains("your return of order " + number + " is stopped, as you asked. You keep the things.");
            assertThat(kept(number)).isZero();

            // twice: nothing more
            int sent = texts(phone).size();
            shopper.read(shopper.post(giveBack(number) + "/withdraw", Map.of()));
            assertThat(texts(phone)).hasSize(sent);

            // and it can be asked for again
            var again = shopper.read(shopper.post(giveBack(number), upi(1, "asha@ybl"))).get("returning");
            assertThat(again.get("step").asString()).isEqualTo("ASKED");
            assertThat(again.get("sentTo").asString()).isEqualTo("UPI ID a***@ybl");
        });
    }

    @Test
    void thingsGoBackOnlyOnceTheyAreDeliveredAndForSevenDays() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 1, phone);
            shopper.signIn(phone);
            var page = shopper.read(shopper.page(number));
            assertThat(page.get("canReturn").asBoolean()).isFalse();
            assertThat(none(page.path("returnBy"))).isTrue();
            assertThat(shopper.refused(giveBack(number), upi(1, "asha.rao@okaxis"), "step"))
                    .isEqualTo("Things can be sent back once the order is delivered.");

            deliver(Admin.owner(mvc, json, jdbc).with(Role.PACKING), number);
            jdbc.sql("update order_status_history set at = at - interval '8 days' where order_id = :id and status = 'delivered'")
                    .param("id", id(number)).update();
            var late = shopper.read(shopper.page(number));
            assertThat(late.get("canReturn").asBoolean()).isFalse();
            assertThat(late.get("returnBy").asString()).isEqualTo(LocalDate.now(INDIA).minusDays(1).toString());
            assertThat(shopper.refused(giveBack(number), upi(1, "asha.rao@okaxis"), "step"))
                    .startsWith("The days to send things back ended on ");
            assertThat(returns(number)).isZero();
        });
    }

    @Test
    void eachWrongAnswerIsToldAtItsPlaceAndNothingIsKept() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 2, phone);
            deliver(Admin.owner(mvc, json, jdbc).with(Role.PACKING), number);
            shopper.signIn(phone);
            var path = giveBack(number);

            assertThat(shopper.refused(path, with(upi(1, "asha.rao@okaxis"), "things", List.of()), "things"))
                    .isEqualTo("Please choose what you send back.");
            assertThat(shopper.refused(path, with(upi(1, "asha.rao@okaxis"), "things",
                    List.of(Map.of("position", 1, "quantity", 1))), "things"))
                    .isEqualTo("Please choose again what you send back: this is not what the order has.");
            assertThat(shopper.refused(path, upi(3, "asha.rao@okaxis"), "things"))
                    .isEqualTo("Please choose again what you send back: this is not what the order has.");
            var nowhere = upi(1, "asha.rao@okaxis");
            nowhere.remove("refundTo");
            assertThat(shopper.refused(path, nowhere, "refundTo")).isEqualTo("Please choose where the money goes.");
            assertThat(shopper.refused(path, upi(1, "asha.rao"), "upi"))
                    .isEqualTo("This is not a UPI ID. It looks like name@okaxis: your UPI app shows it.");
            assertThat(shopper.refused(path, bank("123456789012", "123456789013", "SBIN0001234", "Asha Rao"),
                    "accountAgain")).isEqualTo("The two account numbers are not the same. Please type it again.");
            assertThat(shopper.refused(path, bank("123456789012", "123456789012", "SBIN1234", "Asha Rao"), "ifsc"))
                    .startsWith("An IFSC has 11 letters and digits");
            assertThat(shopper.refused(path, with(upi(1, "asha.rao@okaxis"), "words", "a".repeat(301)), "words"))
                    .isEqualTo("Please keep this under 300 letters.");
            assertThat(returns(number)).isZero();

            // nobody else may
            assertThat(new Browser().post(path, upi(1, "asha.rao@okaxis"))).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(returns(number)).isZero();
        });
    }

    @Test
    void theShopRefusesItWithAReasonThatTheShopperReads() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 1, phone);
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            deliver(packer, number);
            shopper.signIn(phone);
            var path = "/returns/" + number;
            shopper.read(shopper.post(giveBack(number), upi(1, "asha.rao@okaxis")));
            packer.post(path + "/pickup", Map.of("courier", "Shiprocket", "tracking", tracking()));

            int before = left(mug);
            assertThat(packer.refused(HttpMethod.POST, path + "/refuse", Map.of("reason", "   "), "reason")).isNotBlank();
            var refused = packer.post(path + "/refuse", Map.of("reason", "The mug was used"));
            assertThat(refused.get("step").asString()).isEqualTo("REFUSED");
            assertThat(refused.get("refusedBecause").asString()).isEqualTo("The mug was used");
            assertThat(texts(phone).getFirst())
                    .contains("we are sorry, we cannot take back the things of order " + number
                            + ". The reason is on the page of your order.");
            assertThat(left(mug)).isEqualTo(before);
            assertThat(kept(number)).isZero();

            var note = shopper.read(shopper.page(number)).get("returning");
            assertThat(note.get("step").asString()).isEqualTo("REFUSED");
            assertThat(note.get("refusedBecause").asString()).isEqualTo("The mug was used");
            assertThat(packer.refused(HttpMethod.POST, path + "/received", Map.of("deliveryBack", false), "step"))
                    .isEqualTo("This return was refused.");
        });
    }

    @Test
    void whenTheMistakeWasTheShopsTheDeliveryChargeGoesBackToo() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 1, phone);
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            deliver(packer, number);
            shopper.signIn(phone);
            var page = shopper.read(shopper.page(number));
            var each = new BigDecimal(page.get("lines").get(0).get("each").asString());
            var delivery = new BigDecimal(page.get("total").get("delivery").asString());
            assertThat(delivery).isPositive();

            var path = "/returns/" + number;
            shopper.read(shopper.post(giveBack(number), with(upi(1, "asha.rao@okaxis"), "reason", "WRONG")));
            assertThat(packer.get(path).get("deliveryCharged").asString()).isEqualTo(Rupees.of(delivery));
            packer.post(path + "/pickup", Map.of("courier", "Shiprocket", "tracking", tracking()));
            var received = packer.post(path + "/received", Map.of("deliveryBack", true));
            assertThat(received.get("delivery").asString()).isEqualTo(Rupees.of(delivery));
            assertThat(received.get("back").asString()).isEqualTo(Rupees.of(each.add(delivery)));
            assertThat(new BigDecimal(shopper.read(shopper.page(number)).get("returning").get("money").asString()))
                    .isEqualByComparingTo(each.add(delivery));
            assertThat(Admin.each(owner.get("/log?subject=order&id=" + id(number))).map(e -> e.get("sentence").asString()))
                    .contains("Took back the return of order " + number
                            + ": 1 thing is back on the shelf. The delivery charge goes back too.");
        });
    }

    @Test
    void onlyWhoPacksAndWhoSendsTheMoneySeeReturnsAndAParcelNumberIsUsedOnce() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var first = shopper.buy(mug, 1, phone);
            var second = shopper.buy(mug, 1, phone);
            shopper.signIn(phone);
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            for (var n : List.of(first, second)) {
                deliver(packer, n);
                shopper.read(shopper.post(giveBack(n), upi(1, "asha.rao@okaxis")));
            }

            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.GET, "/returns", null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.nobody().send(HttpMethod.GET, "/returns", null)).hasStatus(HttpStatus.UNAUTHORIZED);
            var money = owner.with(Role.MONEY);
            assertThat(money.get("/returns?q=" + first).get("total").asInt()).isOne();
            assertThat(Admin.each(money.get("/returns").get("counts")).map(c -> c.get("step").asString()))
                    .contains("ASKED");
            var pickup = Map.of("courier", "Shiprocket", "tracking", tracking());
            assertThat(money.send(HttpMethod.POST, "/returns/" + first + "/pickup", pickup))
                    .hasStatus(HttpStatus.FORBIDDEN);
            assertThat(packer.sendWithoutToken(HttpMethod.POST, "/returns/" + first + "/pickup", pickup))
                    .hasStatus(HttpStatus.FORBIDDEN);

            packer.post("/returns/" + first + "/pickup", pickup);
            assertThat(packer.refused(HttpMethod.POST, "/returns/" + second + "/pickup",
                    Map.of("courier", "Shiprocket", "tracking", pickup.get("tracking").toLowerCase()), "tracking"))
                    .isEqualTo("This number is already on the return of order " + first + ".");
            assertThat(packer.refused(HttpMethod.GET, "/returns?step=lost", null, "step")).isEqualTo("There is no such step.");
            assertThat(packer.send(HttpMethod.GET, "/returns/" + shopper.buy(mug, 1, phone()), null))
                    .hasStatus(HttpStatus.NOT_FOUND);
        });
    }

    /** Packed, handed to the courier, out and delivered. */
    private static void deliver(Admin packer, String number) {
        var path = "/orders/" + number;
        packer.post(path + "/packed", Map.of());
        packer.post(path + "/shipped", Map.of("courier", "Delhivery", "tracking",
                "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
    }

    private static String giveBack(String number) {
        return "/api/shop/orders/" + number + "/return";
    }

    /** "quantity" of the first thing, a broken one, and the money to this UPI ID. */
    private static Map<String, Object> upi(int quantity, String upi) {
        var ask = new LinkedHashMap<String, Object>();
        ask.put("things", List.of(Map.of("position", 0, "quantity", quantity)));
        ask.put("reason", "DAMAGED");
        ask.put("words", "The handle came off");
        ask.put("refundTo", "UPI");
        ask.put("upi", upi);
        return ask;
    }

    private static Map<String, Object> bank(String account, String again, String ifsc, String holder) {
        var ask = new LinkedHashMap<String, Object>();
        ask.put("things", List.of(Map.of("position", 0, "quantity", 1)));
        ask.put("refundTo", "BANK");
        ask.put("account", account);
        ask.put("accountAgain", again);
        ask.put("ifsc", ifsc);
        ask.put("holder", holder);
        return ask;
    }

    private static Map<String, Object> with(Map<String, Object> ask, String field, Object value) {
        ask.put(field, value);
        return ask;
    }

    private static String tracking() {
        return "RT" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999);
    }

    private static String utr() {
        return "UTR" + ThreadLocalRandom.current().nextLong(100_000_000_000L, 999_999_999_999L);
    }

    private static boolean none(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    /** The returns of this order that count: not stopped by the shopper. */
    private int returns(String number) {
        return jdbc.sql("select count(*) from return_request where order_id = :id and status <> 'withdrawn'")
                .param("id", id(number)).query(Integer.class).single();
    }

    /** The returns of this order that still keep where the money goes. */
    private int kept(String number) {
        return jdbc.sql("select count(*) from return_request where order_id = :id and (upi is not null or account is not null "
                + "or ifsc is not null or holder is not null)").param("id", id(number)).query(Integer.class).single();
    }

    private int left(long variant) {
        return stock.left(List.of(variant)).get(variant);
    }

    private long id(String number) {
        return jdbc.sql("select id from orders where number = :n").param("n", Orders.number(number).orElseThrow())
                .query(Long.class).single();
    }

    /** The texts that came to a phone, newest first. */
    /** An amount as a text has it: a phone shows no ₹ without Unicode. */
    private static String sms(String amount) {
        return amount.replace("₹", "Rs. ");
    }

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
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                var code = texts(phone).stream().map(ORDER_CODE::matcher).filter(Matcher::matches).findFirst()
                        .map(m -> m.group(1)).orElseThrow();
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code)));
            }
            return number;
        }

        /** Signs in with the code that came to this number: the orders it confirmed as a guest join its account. */
        void signIn(String phone) {
            assertThat(post("/api/shop/sign-in/code", Map.of("phone", phone))).hasStatusOk();
            var code = texts(phone).stream().map(SIGN_IN_CODE::matcher).filter(Matcher::matches).findFirst()
                    .map(m -> m.group(1)).orElseThrow();
            assertThat(post("/api/shop/sign-in", Map.of("phone", phone, "code", code))).hasStatusOk();
        }

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        /** The message of a field that the server refused, after making sure it was refused. */
        String refused(String path, Map<String, ?> body, String field) {
            var answer = post(path, body);
            assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            var message = read(answer).path("fields").path(field);
            assertThat(message.isMissingNode()).as("a message for %s in %s", field, read(answer)).isFalse();
            return message.asString();
        }

        JsonNode read(MvcTestResult answer) {
            return ReturnsTests.this.read(answer);
        }
    }

    private JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }
}
