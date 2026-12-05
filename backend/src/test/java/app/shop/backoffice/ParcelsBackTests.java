package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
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
 * Parcels the courier could not deliver: refused at the door, nobody there, or an address not found. The parcel comes
 * back, nothing is to be paid, and the shopper is told why; once it is back, who packs checks it, and what is fine can
 * be bought again. The next order of a mobile number whose parcels came back stands out; once 2 of them were refused at
 * the door, the shop calls the shopper before it packs the next, and packs it only on a yes.
 */
@ShopTest
class ParcelsBackTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Meera Iyer", "house", "12 Temple Street",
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
    void aParcelRefusedAtTheDoorComesBackAndWhatIsFineIsOnTheShelfAgain() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 2, phone);
            // with the account of the order, which alone may ask to send things back
            shopper.signIn(phone);
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            var path = "/orders/" + number;
            send(packer, number);
            packer.post(path + "/out", Map.of());

            var back = packer.post(path + "/not-delivered", Map.of("reason", "REFUSED",
                    "words", "  The man at the door   said he never ordered it "));
            assertThat(back.get("status").asString()).isEqualTo("RETURNING");
            var came = back.get("cameBack");
            assertThat(came.get("reason").asString()).isEqualTo("REFUSED");
            assertThat(came.get("words").asString()).isEqualTo("The man at the door said he never ordered it");
            assertThat(none(came.get("checkedAt"))).isTrue();
            assertThat(came.get("fine").isEmpty()).isTrue();

            // the shopper is told why, as the courier says, and never what the staff wrote
            var told = texts(phone);
            assertThat(told.getFirst()).contains("order " + number + " was not delivered: the courier says it was"
                    + " refused at the door. It comes back to us, and there is nothing to pay.")
                    .doesNotContain("never ordered");
            // pressed twice, taken once: no second text
            assertThat(packer.post(path + "/not-delivered", Map.of("reason", "REFUSED")).get("status").asString())
                    .isEqualTo("RETURNING");
            assertThat(texts(phone)).hasSameSizeAs(told);

            // nothing is to be paid, and the invoice made at packing stays, marked cancelled
            assertThat(jdbc.sql("select p.status from payment p join orders o on o.id = p.order_id where o.number = :n")
                    .param("n", Orders.number(number).orElseThrow()).query(String.class).single()).isEqualTo("void");
            var invoice = packer.send(HttpMethod.GET, path + "/invoice", null);
            assertThat(invoice).hasStatusOk();
            // the lines of the paper break where they break
            assertThat(text(invoice.getResponse().getContentAsByteArray()).replaceAll("\\s+", " ")).contains(
                    "This invoice was cancelled on", "the parcel was not delivered and came back to the shop, and nothing"
                            + " is to be paid.");

            // the shopper's page says so: the way went as far as the courier, and then back
            var page = shopper.read(shopper.page(number));
            assertThat(page.get("status").asString()).isEqualTo("RETURNING");
            assertThat(page.get("notDelivered").asString()).isEqualTo("REFUSED");
            assertThat(Admin.each(page.get("track")).map(s -> s.get("step").asString()))
                    .containsExactly("CONFIRMED", "PACKED", "SHIPPED", "OUT", "RETURNING");
            assertThat(Admin.each(page.get("track")).allMatch(s -> s.get("done").asBoolean())).isTrue();
            assertThat(page.get("canCancel").asBoolean()).isFalse();
            assertThat(page.get("canReturn").asBoolean()).isFalse();
            var ask = shopper.post("/api/shop/orders/" + number + "/return", Map.of("things",
                    List.of(Map.of("position", 0, "quantity", 1)), "refundTo", "UPI", "upi", "meera@okaxis"));
            assertThat(ask).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(shopper.read(ask).get("fields").get("step").asString())
                    .isEqualTo("This order was not delivered: it came back to us, and there is nothing to pay.");

            // it cannot be delivered now, nor its label printed
            assertThat(packer.refused(HttpMethod.POST, path + "/delivered", Map.of(), "step"))
                    .isEqualTo("This order was not delivered: it is on its way back to the shop.");
            assertThat(packer.refused(HttpMethod.GET, path + "/label", null, "step"))
                    .isEqualTo("This parcel was not delivered: it comes back to the shop.");
            assertThat(packer.get("/orders?step=returning&q=" + number).get("total").asInt()).isEqualTo(1);

            // back in the shop: each thing is counted, and what is not fine is written down
            assertThat(packer.refused(HttpMethod.POST, path + "/back", Map.of("fine", List.of()), "fine"))
                    .isEqualTo("Please say for each thing of the order how many are fine.");
            assertThat(packer.refused(HttpMethod.POST, path + "/back", Map.of("fine", List.of(3)), "fine"))
                    .endsWith(": the order has 2, so 0 to 2 of it can be fine.");
            assertThat(packer.refused(HttpMethod.POST, path + "/back", Map.of("fine", List.of(1)), "damage"))
                    .isEqualTo("Please write what was missing or not fine.");
            int before = stock.left(List.of(mug)).get(mug);
            var checked = packer.post(path + "/back", Map.of("fine", List.of(1), "damage", " One mug is cracked. "));
            assertThat(checked.get("status").asString()).isEqualTo("BACK");
            assertThat(checked.get("cameBack").get("fine").get(0).asInt()).isEqualTo(1);
            assertThat(checked.get("cameBack").get("damage").asString()).isEqualTo("One mug is cracked.");
            assertThat(none(checked.get("cameBack").get("checkedAt"))).isFalse();
            assertThat(stock.left(List.of(mug)).get(mug)).isEqualTo(before + 1);
            // pressed twice, put back once
            assertThat(packer.post(path + "/back", Map.of("fine", List.of(2))).get("status").asString())
                    .isEqualTo("BACK");
            assertThat(stock.left(List.of(mug)).get(mug)).isEqualTo(before + 1);
            assertThat(shopper.read(shopper.page(number)).get("status").asString()).isEqualTo("BACK");
            assertThat(texts(phone)).hasSameSizeAs(told);

            var log = Admin.each(Admin.owner(mvc, json, jdbc).get("/log?subject=order&id=" + id(number)))
                    .map(e -> e.get("sentence").asString()).toList();
            assertThat(log).contains("Order " + number + " is coming back: refused at the door.",
                    "Order " + number + " is back in the shop: 1 of 2 things back on the shelf. Not fine: One mug is"
                            + " cracked.");
        });
    }

    @Test
    void theNextOrderOfAMobileNumberWhoseParcelWasRefusedStandsOut() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            var first = shopper.buy(mug, 1, phone);
            send(packer, first);
            packer.post("/orders/" + first + "/not-delivered", Map.of("reason", "REFUSED"));
            assertThat(none(packer.get("/orders/" + first).get("others"))).isTrue();

            var second = shopper.buy(mug, 1, phone);
            assertThat(packer.get("/orders?q=" + second).get("rows").get(0).get("refusals").asInt()).isEqualTo(1);
            var others = packer.get("/orders/" + second).get("others");
            assertThat(others.get("back").asInt()).isEqualTo(1);
            assertThat(others.get("refused").asInt()).isEqualTo(1);

            // nobody there is not a refusal, but it came back too
            send(packer, second);
            var away = packer.post("/orders/" + second + "/not-delivered", Map.of("reason", "AWAY"));
            assertThat(away.get("cameBack").get("reason").asString()).isEqualTo("AWAY");
            assertThat(texts(phone).getFirst()).contains("order " + second + " was not delivered: the courier says"
                    + " nobody was there to take it. It comes back to us, and there is nothing to pay.");
            var firstNow = packer.get("/orders/" + first).get("others");
            assertThat(firstNow.get("back").asInt()).isEqualTo(1);
            assertThat(firstNow.get("refused").asInt()).isZero();
            assertThat(packer.get("/orders?q=" + first).get("rows").get(0).get("refusals").asInt()).isZero();

            // another number's orders are not marked
            var stranger = new Browser().buy(mug, 1, phone());
            assertThat(packer.get("/orders?q=" + stranger).get("rows").get(0).get("refusals").asInt()).isZero();
            assertThat(none(packer.get("/orders/" + stranger).get("others"))).isTrue();
        });
    }

    @Test
    void onlyAParcelWithTheCourierCanComeBackAndAnotherReasonIsWrittenDown() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var number = new Browser().buy(mug, 1, phone);
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            var path = "/orders/" + number;

            assertThat(packer.refused(HttpMethod.POST, path + "/not-delivered", Map.of("reason", "REFUSED"), "step"))
                    .isEqualTo("It is not with the courier yet.");
            packer.post(path + "/packed", Map.of());
            assertThat(packer.refused(HttpMethod.POST, path + "/not-delivered", Map.of("reason", "REFUSED"), "step"))
                    .isEqualTo("It is not with the courier yet.");
            packer.post(path + "/shipped", Map.of("courier", "Shiprocket", "tracking", tracking()));

            assertThat(packer.refused(HttpMethod.POST, path + "/back", Map.of("fine", List.of(1)), "step"))
                    .isEqualTo("Please say first that it was not delivered.");
            assertThat(packer.refused(HttpMethod.POST, path + "/not-delivered", Map.of(), "reason"))
                    .isEqualTo("Please choose why it was not delivered.");
            assertThat(packer.refused(HttpMethod.POST, path + "/not-delivered", Map.of("reason", "OTHER",
                    "words", "   "), "words")).isEqualTo("Please write why it was not delivered.");
            assertThat(packer.refused(HttpMethod.POST, path + "/not-delivered", Map.of("reason", "OTHER",
                    "words", "x".repeat(301)), "words")).isEqualTo("Please keep this under 300 letters.");
            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.POST, path + "/not-delivered",
                    Map.of("reason", "ADDRESS"))).hasStatus(HttpStatus.FORBIDDEN);

            var back = packer.post(path + "/not-delivered", Map.of("reason", "OTHER",
                    "words", "The courier's van broke down and the parcel got wet"));
            assertThat(back.get("status").asString()).isEqualTo("RETURNING");
            assertThat(back.get("cameBack").get("words").asString())
                    .isEqualTo("The courier's van broke down and the parcel got wet");
            assertThat(texts(phone).getFirst()).contains("order " + number + " could not be delivered. It comes back"
                    + " to us, and there is nothing to pay.").doesNotContain("van");
            assertThat(packer.refused(HttpMethod.POST, path + "/cancel", Map.of("reason", "Late"), "step"))
                    .isEqualTo("This order was not delivered: it is on its way back to the shop.");
            // said twice, taken once: what was said first stays
            assertThat(packer.post(path + "/not-delivered", Map.of("reason", "AWAY")).get("cameBack").get("reason")
                    .asString()).isEqualTo("OTHER");

            // all of it is fine: nothing needs to be written
            var checked = packer.post(path + "/back", Map.of("fine", List.of(1)));
            assertThat(checked.get("status").asString()).isEqualTo("BACK");
            assertThat(checked.get("cameBack").get("damage").asString()).isEmpty();
            assertThat(packer.refused(HttpMethod.POST, path + "/not-delivered", Map.of("reason", "AWAY"), "step"))
                    .isEqualTo("This order was not delivered, and is back in the shop.");
        });
    }

    @Test
    void afterTwoParcelsRefusedAtTheDoorTheShopCallsFirstAndPacksOnlyOnAYes() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            var first = shopper.buy(mug, 1, phone);
            var second = shopper.buy(mug, 1, phone);
            var third = shopper.buy(mug, 1, phone);
            var fourth = shopper.buy(mug, 1, phone);

            // one refused parcel: the next stands out, but needs no call
            send(packer, first);
            packer.post("/orders/" + first + "/not-delivered", Map.of("reason", "REFUSED"));
            assertThat(packer.get("/orders?q=" + second).get("rows").get(0).get("call").asBoolean()).isFalse();
            assertThat(none(packer.get("/orders/" + second).get("call"))).isTrue();
            assertThat(packer.refused(HttpMethod.POST, "/orders/" + second + "/call", Map.of("yes", true), "call"))
                    .isEqualTo("This order needs no call: it may be packed as it is.");
            send(packer, second);
            packer.post("/orders/" + second + "/not-delivered", Map.of("reason", "REFUSED"));

            // two: the next is not packed before the shopper says yes on the phone
            var path = "/orders/" + third;
            var row = packer.get("/orders?q=" + third).get("rows").get(0);
            assertThat(row.get("refusals").asInt()).isEqualTo(2);
            assertThat(row.get("call").asBoolean()).isTrue();
            assertThat(none(packer.get(path).get("call").get("saidYes"))).isTrue();
            assertThat(packer.refused(HttpMethod.POST, path + "/packed", Map.of(), "call")).isEqualTo("Please call the"
                    + " shopper first: parcels to this mobile number were refused at the door before. Pack it only"
                    + " when they say yes.");
            assertThat(packer.refused(HttpMethod.POST, path + "/call", Map.of(), "yes"))
                    .isEqualTo("Please say what the shopper said.");
            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.POST, path + "/call", Map.of("yes", true)))
                    .hasStatus(HttpStatus.FORBIDDEN);

            // a yes: it may be packed; said twice, taken once
            var yes = packer.post(path + "/call", Map.of("yes", true));
            assertThat(yes.get("status").asString()).isEqualTo("CONFIRMED");
            var saidYes = yes.get("call").get("saidYes");
            assertThat(none(saidYes)).isFalse();
            assertThat(packer.post(path + "/call", Map.of("yes", true)).get("call").get("saidYes")).isEqualTo(saidYes);
            assertThat(packer.get("/orders?q=" + third).get("rows").get(0).get("call").asBoolean()).isFalse();
            // a no after the yes is not taken: to cancel it now, the shop writes why
            assertThat(packer.refused(HttpMethod.POST, path + "/call", Map.of("yes", false), "call"))
                    .isEqualTo("This order no longer waits for the call. To cancel it, write why.");
            assertThat(packer.post(path + "/packed", Map.of()).get("status").asString()).isEqualTo("PACKED");
            assertThat(packer.get(path).get("call").get("saidYes")).isEqualTo(saidYes);

            // a no: the order is cancelled, what it sold can be bought again, and the shopper gets a text
            int told = texts(phone).size();
            int before = stock.left(List.of(mug)).get(mug);
            var no = packer.post("/orders/" + fourth + "/call", Map.of("yes", false));
            assertThat(no.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(no.get("cancelledBy").asString()).isEqualTo("The shop");
            assertThat(no.get("cancelReason").asString())
                    .isEqualTo("You told us on the phone that you no longer want this order.");
            assertThat(stock.left(List.of(mug)).get(mug)).isEqualTo(before + 1);
            assertThat(texts(phone)).hasSize(told + 1);
            assertThat(texts(phone).getFirst()).contains("we had to cancel order " + fourth + ".");
            // pressed twice: nothing more
            assertThat(packer.post("/orders/" + fourth + "/call", Map.of("yes", false)).get("status").asString())
                    .isEqualTo("CANCELLED");
            assertThat(texts(phone)).hasSize(told + 1);

            assertThat(Admin.each(owner.get("/log?subject=order&id=" + id(third))).map(e -> e.get("sentence")
                    .asString())).contains("Called the shopper of order " + third + ": they said yes, so it may be"
                            + " packed.");
            assertThat(Admin.each(owner.get("/log?subject=order&id=" + id(fourth))).map(e -> e.get("sentence")
                    .asString())).contains("Called the shopper of order " + fourth + ": they said no, so it was"
                            + " cancelled.");
        });
    }

    /** Packed and handed to the courier, with a parcel number of its own. */
    private static void send(Admin packer, String number) {
        packer.post("/orders/" + number + "/packed", Map.of());
        packer.post("/orders/" + number + "/shipped", Map.of("courier", "Shiprocket", "tracking", tracking()));
    }

    private static String tracking() {
        return "SR" + ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_999_999_999L);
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

    private static String text(byte[] pdf) {
        try (var doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean none(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull();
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

        void put(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        MvcTestResult place(String phone) {
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            return post("/api/shop/orders", form);
        }

        String buy(long variant, int quantity, String phone) {
            put(variant, quantity);
            var placed = read(place(phone));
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

        JsonNode read(MvcTestResult answer) {
            return ParcelsBackTests.this.read(answer);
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
