package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import app.shop.price.Prices;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The cart of a guest, as the shop website changes and reads it. Every test is a browser of its own. */
@ShopTest
class CartTests {

    private static final String CART = "/api/shop/cart";
    private static final String MUG = "chai-mug-320-ml";
    private static final String UMBRELLA = "wide-umbrella-one-hand-open";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    Stock stock;

    @Autowired
    Prices prices;

    /** The cookie this browser was given. */
    private @Nullable Cookie guest;

    @Test
    void aBrowserWithoutACartHasAnEmptyOne() {
        var answer = mvc.get().uri(CART).exchange();
        assertThat(answer.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        var cart = read(answer);
        assertThat(cart.get("count").asInt()).isZero();
        assertThat(cart.get("lines")).isEmpty();
        assertThat(cart.get("total").get("door").asString()).isEqualTo("0.00");
        assertThat(cart.get("total").has("toFree")).isFalse();
        assertThat(cart.has("arrival")).isFalse();
        assertThat(cart.get("place").get("name").asString()).isEqualTo("Bengaluru");
    }

    @Test
    void theFirstChangeGivesTheBrowserACookieOfItsOwn() {
        var answer = set(variant(MUG, null), 1, UUID.randomUUID());
        assertThat(answer.getResponse().getHeader(HttpHeaders.SET_COOKIE)).startsWith("guest=")
                .contains("Path=/", "Max-Age=31536000", "HttpOnly", "SameSite=Lax");
        read(answer);
        var cart = cart();
        assertThat(cart.get("version").asInt()).isEqualTo(1);
        assertThat(cart.get("count").asInt()).isEqualTo(1);
        assertThat(cart.get("lines")).singleElement().satisfies(line -> {
            assertThat(line.get("slug").asString()).isEqualTo(MUG);
            assertThat(line.get("quantity").asInt()).isEqualTo(1);
            assertThat(line.get("most").asInt()).isEqualTo(9);
            assertThat(line.get("each").asString()).isEqualTo("249.00");
            assertThat(line.get("stand").asString()).isEqualTo("OK");
            assertThat(line.has("was")).isFalse();
            assertThat(line.get("picture").get("alt").asString()).isNotBlank();
        });
        var total = cart.get("total");
        assertThat(total.get("items").asString()).isEqualTo("249.00");
        assertThat(total.get("delivery").asString()).isEqualTo("49.00");
        assertThat(total.get("door").asString()).isEqualTo("298.00");
        assertThat(total.get("toFree").asString()).isEqualTo("250.00");
        assertThat(cart.get("arrival").get("day").asString()).isNotEqualTo("Sunday");
    }

    @Test
    void aChangeSentTwiceCountsOnce() {
        long mug = variant(MUG, null);
        var first = UUID.randomUUID();
        read(set(mug, 1, first));
        read(set(mug, 3, UUID.randomUUID()));
        var again = read(set(mug, 1, first));
        assertThat(again.get("version").asInt()).isEqualTo(2);
        assertThat(again.get("lines").get(0).get("quantity").asInt()).isEqualTo(3);
    }

    @Test
    void whatCannotBeSentIsRefusedInWords() {
        refused(set(variant(MUG, null), 10, UUID.randomUUID()), "9 is the most of one thing in one order.");
        refused(set(variant("reading-lamp-warm-light", "Green"), 3, UUID.randomUUID()), "Only 2 left.");
        refused(set(variant("everyday-shoes", "Black"), 1, UUID.randomUUID()), "This is sold out.");
        refused(set(Long.MAX_VALUE, 1, UUID.randomUUID()), "This is not sold any more.");
        var withoutKey = mvc.put().uri(CART + "/" + variant(MUG, null)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":1}");
        assertThat(withoutKey).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(cart().get("count").asInt()).isZero();
    }

    @Test
    void lessIsAlwaysTakenAndUndoPutsAThingBackWhereItWas() {
        long mug = variant(MUG, null);
        read(set(mug, 2, UUID.randomUUID()));
        read(set(variant(UMBRELLA, null), 1, UUID.randomUUID()));
        assertThat(slugs(cart())).containsExactly(UMBRELLA, MUG);
        var out = read(set(mug, 0, UUID.randomUUID()));
        assertThat(slugs(out)).containsExactly(UMBRELLA);
        assertThat(out.get("count").asInt()).isEqualTo(1);
        // put back at once: in its old place, not as the newest thing
        assertThat(slugs(read(set(mug, 2, UUID.randomUUID())))).containsExactly(UMBRELLA, MUG);
    }

    @Test
    void deliveryIsFreeFromTheAmountTheCartCountsDownTo() {
        long mug = variant(MUG, null);
        var two = read(set(mug, 2, UUID.randomUUID())).get("total");
        assertThat(two.get("delivery").asString()).isEqualTo("49.00");
        assertThat(two.get("toFree").asString()).isEqualTo("1.00");
        var three = read(set(mug, 3, UUID.randomUUID())).get("total");
        assertThat(three.get("delivery").asString()).isEqualTo("0.00");
        assertThat(three.get("door").asString()).isEqualTo("747.00");
        assertThat(three.get("freeFrom").asString()).isEqualTo("499.00");
        assertThat(three.has("toFree")).isFalse();
    }

    @Test
    void cashOnDeliveryGoesUpToTheLimit() {
        long umbrella = variant(UMBRELLA, null);
        var eight = read(set(umbrella, 8, UUID.randomUUID())).get("total");
        assertThat(eight.get("door").asString()).isEqualTo("4792.00");
        assertThat(eight.get("overCashLimit").asBoolean()).isFalse();
        var nine = read(set(umbrella, 9, UUID.randomUUID())).get("total");
        assertThat(nine.get("overCashLimit").asBoolean()).isTrue();
        assertThat(nine.get("cashLimit").asString()).isEqualTo("5000.00");
    }

    @Test
    void aThingThatRunsOutStaysInTheCartButIsNotCounted() {
        long lamp = variant("reading-lamp-warm-light", "Green");
        read(set(lamp, 2, UUID.randomUUID()));
        try {
            stock.set(lamp, 1);
            var few = cart().get("lines").get(0);
            assertThat(few.get("stand").asString()).isEqualTo("FEW");
            assertThat(few.get("quantity").asInt()).isEqualTo(2);
            assertThat(few.get("left").asInt()).isEqualTo(1);
            assertThat(few.get("most").asInt()).isEqualTo(1);
            assertThat(few.get("sum").asString()).isEqualTo(few.get("each").asString());

            stock.set(lamp, 0);
            var gone = cart();
            assertThat(gone.get("lines").get(0).get("stand").asString()).isEqualTo("SOLD_OUT");
            assertThat(gone.get("count").asInt()).isEqualTo(2);
            assertThat(gone.get("total").get("items").asString()).isEqualTo("0.00");
            assertThat(gone.has("arrival")).isFalse();
            assertThat(read(set(lamp, 1, UUID.randomUUID())).get("lines").get(0).get("quantity").asInt()).isEqualTo(1);
        } finally {
            stock.set(lamp, 2);
        }
    }

    @Test
    void aNewPriceIsShownWithTheOldOne() {
        long mug = variant(MUG, null);
        read(set(mug, 1, UUID.randomUUID()));
        try {
            prices.set(mug, new BigDecimal("199.00"));
            var line = cart().get("lines").get(0);
            assertThat(line.get("each").asString()).isEqualTo("199.00");
            assertThat(line.get("was").asString()).isEqualTo("249.00");
        } finally {
            prices.set(mug, new BigDecimal("249.00"));
        }
        assertThat(cart().get("lines").get(0).has("was")).isFalse();
    }

    /** A change, sent with the cookie of this browser; a cookie given in return is kept. */
    private MvcTestResult set(long variant, int quantity, UUID key) {
        var request = mvc.put().uri(CART + "/" + variant).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":" + quantity + ",\"key\":\"" + key + "\"}");
        if (guest != null) {
            request = request.cookie(guest);
        }
        var answer = request.exchange();
        var given = answer.getResponse().getCookie("guest");
        if (given != null) {
            guest = given;
        }
        return answer;
    }

    private JsonNode cart() {
        var request = mvc.get().uri(CART);
        return read((guest == null ? request : request.cookie(guest)).exchange());
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static void refused(MvcTestResult answer, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(message);
    }

    /** The first kind of a product, or the first of a colour. */
    private long variant(String slug, @Nullable String colour) {
        var answer = mvc.get().uri("/api/shop/products/" + slug).exchange();
        for (var choice : read(answer).get("choices")) {
            if (colour == null || choice.get("colour").asString().equals(colour)) {
                return choice.get("id").asLong();
            }
        }
        throw new AssertionError("There is no " + colour + " " + slug + ".");
    }

    private static List<String> slugs(JsonNode cart) {
        return cart.get("lines").findValuesAsString("slug");
    }
}
