package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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

/** The wishlist of a guest, and the moves between it and the cart. Every test is a browser of its own. */
@ShopTest
class WishlistTests {

    private static final String WISHLIST = "/api/shop/wishlist";
    private static final String MUG = "chai-mug-320-ml";
    private static final String KURTA = "cotton-kurta";
    private static final String SHOES = "everyday-shoes";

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
    void aBrowserWithoutAWishlistHasAnEmptyOne() {
        var answer = mvc.get().uri(WISHLIST).exchange();
        assertThat(answer.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        var list = read(answer);
        assertThat(list.get("count").asInt()).isZero();
        assertThat(list.get("rows")).isEmpty();
    }

    @Test
    void theHeartSavesAThingWithItsPriceAndTheCartsCookie() {
        var answer = save(MUG, "Pink", "", true, UUID.randomUUID());
        assertThat(answer.getResponse().getHeader(HttpHeaders.SET_COOKIE)).startsWith("guest=");
        var list = read(answer);
        assertThat(list.get("version").asInt()).isEqualTo(1);
        assertThat(list.get("count").asInt()).isEqualTo(1);
        assertThat(list.get("rows")).singleElement().satisfies(row -> {
            assertThat(row.get("slug").asString()).isEqualTo(MUG);
            assertThat(row.get("name").asString()).isEqualTo("Chai mug, 320 ml");
            assertThat(row.get("colour").asString()).isEqualTo("Pink");
            assertThat(row.get("size").asString()).isEmpty();
            assertThat(row.get("variant").asLong()).isEqualTo(kind(MUG, "Pink", "").get("id").asLong());
            assertThat(row.get("price").asString()).isEqualTo("249.00");
            assertThat(row.get("stand").asString()).isEqualTo("OK");
            assertThat(row.has("was")).isFalse();
            assertThat(row.has("left")).isFalse();
            assertThat(row.get("picture").get("alt").asString()).isNotBlank();
            assertThat(row.get("saved").asString()).isNotBlank();
        });

        // the same thing saved again stays one row; another colour is another row, and the newest comes first
        read(save(MUG, "Pink", "", true, UUID.randomUUID()));
        var two = read(save(MUG, "Blue", "", true, UUID.randomUUID()));
        assertThat(two.get("count").asInt()).isEqualTo(2);
        assertThat(two.get("rows").findValuesAsString("colour")).containsExactly("Blue", "Pink");

        // the cart of this browser is the same guest's
        assertThat(cart().get("count").asInt()).isZero();
    }

    @Test
    void aChangeSentTwiceCountsOnce() {
        var first = UUID.randomUUID();
        read(save(MUG, "Pink", "", true, first));
        read(save(MUG, "Pink", "", false, UUID.randomUUID()));
        var again = read(save(MUG, "Pink", "", true, first));
        assertThat(again.get("version").asInt()).isEqualTo(2);
        assertThat(again.get("rows")).isEmpty();
    }

    @Test
    void undoBringsBackTheDayAndThePriceOfSaving() {
        var mug = kind(MUG, "Pink", "").get("id").asLong();
        var saved = read(save(MUG, "Pink", "", true, UUID.randomUUID())).get("rows").get(0).get("saved").asString();
        try {
            prices.set(mug, new BigDecimal("199.00"));
            var cheaper = wishlist().get("rows").get(0);
            assertThat(cheaper.get("price").asString()).isEqualTo("199.00");
            assertThat(cheaper.get("was").asString()).isEqualTo("249.00");

            read(save(MUG, "Pink", "", false, UUID.randomUUID()));
            assertThat(wishlist().get("count").asInt()).isZero();
            var back = read(save(MUG, "Pink", "", true, UUID.randomUUID())).get("rows").get(0);
            assertThat(back.get("was").asString()).isEqualTo("249.00");
            assertThat(back.get("saved").asString()).isEqualTo(saved);
        } finally {
            prices.set(mug, new BigDecimal("249.00"));
        }
        assertThat(wishlist().get("rows").get(0).has("was")).isFalse();
    }

    @Test
    void aSizeIsChosenBeforeAThingMovesToTheCart() {
        var open = read(save(KURTA, "Yellow", "", true, UUID.randomUUID())).get("rows").get(0);
        assertThat(open.has("variant")).isFalse();
        assertThat(open.get("size").asString()).isEmpty();
        assertThat(open.get("price").asString()).isEqualTo(kind(KURTA, "Yellow", "M").get("price").get("items").asString());

        refused(move(KURTA, "Yellow", "", UUID.randomUUID()), "Choose a size first.");
        refused(move(KURTA, "Yellow", "XL", UUID.randomUUID()), "This is sold out.");
        assertThat(wishlist().get("count").asInt()).isEqualTo(1);

        var key = UUID.randomUUID();
        var lists = read(move(KURTA, "Yellow", "M", key));
        assertThat(lists.get("wishlist").get("rows")).isEmpty();
        assertThat(lists.get("cart").get("lines")).singleElement().satisfies(line -> {
            assertThat(line.get("slug").asString()).isEqualTo(KURTA);
            assertThat(line.get("size").asString()).isEqualTo("M");
            assertThat(line.get("quantity").asInt()).isEqualTo(1);
        });

        // the same move sent again moves nothing more
        var again = read(move(KURTA, "Yellow", "M", key));
        assertThat(again.get("cart").get("count").asInt()).isEqualTo(1);
        assertThat(again.get("wishlist").get("count").asInt()).isZero();
    }

    @Test
    void whatCannotMoveStaysWithTheReason() {
        var shoes = read(save(SHOES, "Black", "", true, UUID.randomUUID())).get("rows").get(0);
        assertThat(shoes.get("stand").asString()).isEqualTo("SOLD_OUT");
        refused(move(SHOES, "Black", "8", UUID.randomUUID()), "This is sold out.");
        assertThat(wishlist().get("count").asInt()).isEqualTo(1);
        assertThat(cart().get("count").asInt()).isZero();

        refused(save(SHOES, "Gold", "", true, UUID.randomUUID()), "This colour is not sold any more.");
        refused(save(SHOES, "Green", "13", true, UUID.randomUUID()), "Size 13 is not sold any more.");
        refused(save("no-such-thing", "Green", "", true, UUID.randomUUID()), "This is not sold any more.");
        // taking out what is not there is fine
        read(save("no-such-thing", "Green", "", false, UUID.randomUUID()));
    }

    @Test
    void aFewLeftIsSaidOnlyOfAChosenKind() {
        var lamp = read(save("reading-lamp-warm-light", "Green", "", true, UUID.randomUUID())).get("rows").get(0);
        assertThat(lamp.get("left").asInt()).isEqualTo(2);
        var kurta = read(save(KURTA, "Yellow", "", true, UUID.randomUUID())).get("rows").get(0);
        assertThat(kurta.has("left")).isFalse();
    }

    @Test
    void saveForLaterMovesAThingWithItsSizeOutOfTheCart() {
        var m = kind(KURTA, "Yellow", "M").get("id").asLong();
        var key = UUID.randomUUID();
        read(request(mvc.put().uri("/api/shop/cart/" + m).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":2,\"key\":\"" + UUID.randomUUID() + "\"}")));
        var lists = read(later(m, key));
        assertThat(lists.get("cart").get("count").asInt()).isEqualTo(1);
        assertThat(lists.get("wishlist").get("rows")).singleElement().satisfies(row -> {
            assertThat(row.get("colour").asString()).isEqualTo("Yellow");
            assertThat(row.get("size").asString()).isEqualTo("M");
            assertThat(row.get("variant").asLong()).isEqualTo(m);
        });
        assertThat(read(later(m, key)).get("cart").get("count").asInt()).isEqualTo(1);
        assertThat(read(later(m, UUID.randomUUID())).get("cart").get("count").asInt()).isZero();

        // Undo of "Move to cart" is a move back: the row keeps its day
        var saved = wishlist().get("rows").get(0).get("saved").asString();
        read(move(KURTA, "Yellow", "M", UUID.randomUUID()));
        var back = read(later(m, UUID.randomUUID())).get("wishlist").get("rows").get(0);
        assertThat(back.get("saved").asString()).isEqualTo(saved);
    }

    private MvcTestResult save(String slug, String colour, String size, boolean saved, UUID key) {
        return request(mvc.put().uri(WISHLIST + "/" + slug).contentType(MediaType.APPLICATION_JSON).content(
                "{\"colour\":\"%s\",\"size\":\"%s\",\"saved\":%s,\"key\":\"%s\"}".formatted(colour, size, saved, key)));
    }

    private MvcTestResult move(String slug, String colour, String size, UUID key) {
        return request(mvc.post().uri(WISHLIST + "/" + slug + "/to-cart").contentType(MediaType.APPLICATION_JSON)
                .content("{\"colour\":\"%s\",\"size\":\"%s\",\"key\":\"%s\"}".formatted(colour, size, key)));
    }

    private MvcTestResult later(long variant, UUID key) {
        return request(mvc.post().uri("/api/shop/cart/" + variant + "/to-wishlist")
                .contentType(MediaType.APPLICATION_JSON).content("{\"key\":\"" + key + "\"}"));
    }

    /** A request sent with the cookie of this browser; a cookie given in return is kept. */
    private MvcTestResult request(MockMvcTester.MockMvcRequestBuilder request) {
        var answer = (guest == null ? request : request.cookie(guest)).exchange();
        var given = answer.getResponse().getCookie("guest");
        if (given != null) {
            guest = given;
        }
        return answer;
    }

    private JsonNode wishlist() {
        return read(request(mvc.get().uri(WISHLIST)));
    }

    private JsonNode cart() {
        return read(request(mvc.get().uri("/api/shop/cart")));
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static void refused(MvcTestResult answer, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(message);
    }

    /** One kind of a product, as its page shows it. */
    private JsonNode kind(String slug, String colour, String size) {
        for (var choice : read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices")) {
            if (choice.get("colour").asString().equals(colour) && choice.get("size").asString().equals(size)) {
                return choice;
            }
        }
        throw new AssertionError("There is no " + colour + " " + size + " " + slug + ".");
    }
}
