package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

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
 * After the order: who packs it marks it packed, hands it to the courier, sees it go out and delivered, and the
 * shopper gets a text at each step. The shopper may cancel while it is still in the shop; the shop may cancel with a
 * reason. Steps are taken once and only forwards.
 */
@ShopTest
class AfterTheOrderTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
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
    void anOrderGoesFromPackedToDeliveredWithATextAtEachStep() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 1, phone);
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            var path = "/orders/" + number;

            assertThat(texts(phone).getFirst()).contains("order " + number + " is placed. It arrives by")
                    .contains("in cash when it comes.");
            var page = shopper.read(shopper.page(number));
            assertThat(page.get("canCancel").asBoolean()).isTrue();
            assertThat(page.get("track").get(0).get("done").asBoolean()).isTrue();
            assertThat(page.get("track").get(1).get("done").asBoolean()).isFalse();

            // it is in the list of what to pack, and the step after it cannot be skipped to
            var list = packer.get("/orders?step=confirmed&q=" + number);
            assertThat(list.get("rows").get(0).get("number").asString()).isEqualTo(number);
            assertThat(packer.refused(HttpMethod.POST, path + "/shipped",
                    Map.of("courier", "Delhivery", "tracking", "DL12345"), "step")).isEqualTo("Please pack it first.");

            assertThat(packer.post(path + "/packed", Map.of()).get("status").asString()).isEqualTo("PACKED");
            // pressed twice, taken once
            assertThat(packer.post(path + "/packed", Map.of()).get("status").asString()).isEqualTo("PACKED");

            var tracking = "DL" + ThreadLocalRandom.current().nextInt(10_000, 99_999);
            var shipped = packer.post(path + "/shipped", Map.of("courier", "  Delhivery ", "tracking", tracking,
                    "link", "https://example.com/track"));
            assertThat(shipped.get("status").asString()).isEqualTo("SHIPPED");
            assertThat(shipped.get("parcel").get("courier").asString()).isEqualTo("Delhivery");
            assertThat(texts(phone).getFirst()).contains("is on its way with Delhivery, parcel number " + tracking)
                    .contains("Please pay Rs. ").doesNotContain("https://");

            // now the shopper may not cancel, and is told what to do instead
            assertThat(shopper.read(shopper.page(number)).get("canCancel").asBoolean()).isFalse();
            var refused = shopper.post("/api/shop/orders/" + number + "/cancel", Map.of());
            assertThat(refused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(shopper.read(refused).get("fields").get("step").asString()).isEqualTo(Orders.LEFT);

            // no step back
            assertThat(packer.refused(HttpMethod.POST, path + "/packed", Map.of(), "step"))
                    .isEqualTo("This order has left the shop already.");

            assertThat(packer.post(path + "/out", Map.of()).get("status").asString()).isEqualTo("OUT");
            assertThat(texts(phone).getFirst()).contains("is out for delivery today.");
            assertThat(packer.post(path + "/delivered", Map.of()).get("status").asString()).isEqualTo("DELIVERED");
            assertThat(texts(phone).getFirst()).contains("was delivered. Thank you");
            assertThat(packer.refused(HttpMethod.POST, path + "/cancel", Map.of("reason", "Late"), "step"))
                    .isEqualTo("This order was delivered already.");

            var track = shopper.read(shopper.page(number)).get("track");
            assertThat(Admin.each(track).allMatch(s -> s.get("done").asBoolean())).isTrue();
            assertThat(jdbc.sql("select p.status from payment p join orders o on o.id = p.order_id where o.number = :n")
                    .param("n", Orders.number(number).orElseThrow()).query(String.class).single()).isEqualTo("collected");

            // each step that moved it is in the log once
            var owner = Admin.owner(mvc, json, jdbc);
            var log = Admin.each(owner.get("/log?subject=order&id=" + id(number))).map(e -> e.get("sentence").asString())
                    .toList();
            assertThat(log).containsExactlyInAnyOrder("Packed order " + number + ".",
                    "Handed order " + number + " to Delhivery, parcel number " + tracking + ".",
                    "Sent order " + number + " out for delivery.", "Delivered order " + number + ".");
        });
    }

    @Test
    void theShopperCancelsWhileItIsInTheShopAndTheMugIsOnTheShelfAgain() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            int before = stock.left(List.of(mug)).get(mug);
            var number = shopper.buy(mug, 2, phone);
            assertThat(stock.left(List.of(mug)).get(mug)).isEqualTo(before - 2);

            var page = shopper.read(shopper.post("/api/shop/orders/" + number + "/cancel", Map.of()));
            assertThat(page.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(page.get("canCancel").asBoolean()).isFalse();
            assertThat(page.get("cancelled").get("by").asString()).isEqualTo("SHOPPER");
            assertThat(stock.left(List.of(mug)).get(mug)).isEqualTo(before);
            assertThat(texts(phone).getFirst()).contains("is cancelled, as you asked. There is nothing to pay.");

            // twice: nothing more comes back
            shopper.read(shopper.post("/api/shop/orders/" + number + "/cancel", Map.of()));
            assertThat(stock.left(List.of(mug)).get(mug)).isEqualTo(before);
            assertThat(jdbc.sql("select p.status from payment p join orders o on o.id = p.order_id where o.number = :n")
                    .param("n", Orders.number(number).orElseThrow()).query(String.class).single()).isEqualTo("void");

            // nobody else may
            var other = new Browser();
            assertThat(other.post("/api/shop/orders/" + number + "/cancel", Map.of())).hasStatus(HttpStatus.NOT_FOUND);
        });
    }

    @Test
    void theShopCancelsOnlyWithAReasonThatTheShopperReads() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var number = new Browser().buy(mug, 1, phone);
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            var path = "/orders/" + number + "/cancel";
            assertThat(packer.refused(HttpMethod.POST, path, Map.of("reason", "   "), "reason")).isNotBlank();
            var cancelled = packer.post(path, Map.of("reason", "The mug broke while packing"));
            assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(cancelled.get("cancelReason").asString()).isEqualTo("The mug broke while packing");
            assertThat(texts(phone).getFirst()).contains("we are sorry, we had to cancel order " + number
                    + ". The reason is on the page of your order. There is nothing to pay.");
        });
    }

    @Test
    void onlyWhoPacksSeesTheOrdersAndAParcelNumberIsUsedOnce() {
        long mug = mug();
        keeping(mug, () -> {
            var shopper = new Browser();
            var first = shopper.buy(mug, 1, phone());
            var second = shopper.buy(mug, 1, phone());
            var owner = Admin.owner(mvc, json, jdbc);

            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.GET, "/orders", null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.nobody().send(HttpMethod.GET, "/orders", null)).hasStatus(HttpStatus.UNAUTHORIZED);
            var packer = owner.with(Role.PACKING);
            assertThat(packer.sendWithoutToken(HttpMethod.POST, "/orders/" + first + "/packed", Map.of()))
                    .hasStatus(HttpStatus.FORBIDDEN);

            var tracking = "XB" + ThreadLocalRandom.current().nextInt(100_000, 999_999);
            for (var n : List.of(first, second)) {
                packer.post("/orders/" + n + "/packed", Map.of());
            }
            packer.post("/orders/" + first + "/shipped", Map.of("courier", "Xpressbees", "tracking", tracking));
            assertThat(packer.refused(HttpMethod.POST, "/orders/" + second + "/shipped",
                    Map.of("courier", "Xpressbees", "tracking", tracking.toLowerCase()), "tracking"))
                    .isEqualTo("This number is already on order " + first + ".");

            // one that waits for its code is not listed, nor can it be packed
            shopper.put(mug, 1);
            var waiting = shopper.read(shopper.place(phone())).get("number").asString();
            assertThat(packer.get("/orders?q=" + waiting).get("total").asInt()).isZero();
            assertThat(packer.send(HttpMethod.POST, "/orders/" + waiting + "/packed", Map.of()))
                    .hasStatus(HttpStatus.NOT_FOUND);
        });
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

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        JsonNode read(MvcTestResult answer) {
            return AfterTheOrderTests.this.read(answer);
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
