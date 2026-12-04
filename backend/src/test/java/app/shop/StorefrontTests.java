package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@ShopTest
class StorefrontTests {

    private static final String SHOP = "/api/shop";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    JsonNode get(String path) {
        var answer = mvc.get().uri(path).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    @Test
    void everyCardShowsThePriceAtTheDoor() {
        var cards = get(SHOP + "/products").get("cards");
        assertThat(cards).hasSize(12);
        for (var card : cards) {
            var price = card.get("price");
            var items = new BigDecimal(price.get("items").asString());
            var delivery = new BigDecimal(price.get("delivery").asString());
            assertThat(new BigDecimal(price.get("door").asString())).isEqualTo(items.add(delivery));
            assertThat(delivery).isEqualTo(items.compareTo(new BigDecimal("499")) >= 0 ? "0.00" : "49.00");
            assertThat(card.get("arrival").get("day").asString()).isNotEqualTo("Sunday");
            assertThat(card.get("picture").get("alt").asString()).isNotBlank();
        }
    }

    @Test
    void departmentsShowOnlyTheirProducts() {
        assertThat(get(SHOP + "/products?department=kids").get("cards")).singleElement()
                .satisfies(c -> assertThat(c.get("slug").asString()).isEqualTo("wooden-toy-train"));
        assertThat(mvc.get().uri(SHOP + "/products?department=nothing-here")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void theProductPageShowsTheLabelTheRulesAskFor() {
        var page = get(SHOP + "/products/cotton-kurta");
        assertThat(page.get("label").findValuesAsString("name")).contains("Country of origin", "Common name", "Net quantity",
                "Made by", "Consumer care");
        assertThat(page.get("choices")).allSatisfy(c -> assertThat(c.get("mrp").asString()).isEqualTo("999.00"));
        assertThat(page.get("sizes")).extracting(JsonNode::asString).containsExactly("S", "M", "L", "XL");
    }

    @Test
    void theNumberLeftIsOnlySaidWhenItMatters() {
        var lamp = get(SHOP + "/products/reading-lamp-warm-light").get("choices");
        assertThat(lamp).anySatisfy(c -> {
            assertThat(c.get("colour").asString()).isEqualTo("Green");
            assertThat(c.get("left").asInt()).isEqualTo(2);
        });
        assertThat(lamp).anySatisfy(c -> assertThat(c.has("left")).isFalse());
    }

    @Test
    void aSoldOutColourIsShownAsSoldOut() {
        var colours = get(SHOP + "/products/everyday-shoes").get("colours");
        assertThat(colours).filteredOn(c -> c.get("soldOut").asBoolean()).extracting(c -> c.get("name").asString())
                .containsExactly("Black");
    }

    @Test
    void farPlacesTakeLonger() {
        var near = get(SHOP + "/products/cotton-kurta?pin=560001").get("arrival").get("date").asString();
        var far = get(SHOP + "/products/cotton-kurta?pin=700001").get("arrival").get("date").asString();
        assertThat(far).isGreaterThan(near);
        assertThat(get(SHOP + "/places/700001").get("name").asString()).isEqualTo("Kolkata");
    }

    @Test
    void aWrongPinIsExplainedInWords() {
        var answer = mvc.get().uri(SHOP + "/places/12").exchange();
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains("A PIN code has 6 digits.");
        assertThat(mvc.get().uri(SHOP + "/places/999999")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void photosComeInSmallSizes() {
        var picture = get(SHOP + "/products").get("cards").get(0).get("picture");
        var photo = mvc.get().uri("/media/" + picture.get("id").asString() + "/320.webp").exchange();
        assertThat(photo).hasStatusOk().headers().hasValue("Cache-Control", "max-age=31536000, public, immutable");
        assertThat(photo.getResponse().getContentAsByteArray().length).isBetween(500, 40_000);
        assertThat(mvc.get().uri("/media/" + picture.get("id").asString() + "/7.webp")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void searchInNormalWords() {
        var wall = get(SHOP + "/products?q=red kurta under 900");
        assertThat(wall.get("cards")).singleElement().satisfies(c -> {
            assertThat(c.get("slug").asString()).isEqualTo("cotton-kurta");
            assertThat(c.get("colour").asString()).isEqualTo("Red");
            assertThat(c.get("price").get("door").asString()).isEqualTo("899.00");
            assertThat(c.get("picture").get("alt").asString()).isEqualTo("Kurta in red");
        });
        assertThat(wall.get("chips").findValuesAsString("label")).containsExactly("In red", "Kurta", "Up to ₹900 at your door");
        assertThat(wall.get("total").asInt()).isEqualTo(1);
        assertThat(wall.get("near").asBoolean()).isFalse();
        var other = get(SHOP + "/products?q=red kurta&without=colour:red&with=size:M&with=price:-1000&sort=price&exact=true");
        assertThat(other.get("chips").findValuesAsString("key")).containsExactly("word:kurta", "size:M", "price:-1000");
        assertThat(get(SHOP).get("examples")).hasSize(6);
    }

    /** The menu offers the videos only while there are some, so they never open on an empty page. */
    @Test
    @Transactional
    void theVideosAreOfferedOnlyWhileSomeProductHasAFilm() {
        assertThat(get(SHOP).get("films").asBoolean()).isTrue();
        jdbc.sql("delete from product_video").update();
        assertThat(get(SHOP + "/videos").get("reels")).isEmpty();
        assertThat(get(SHOP).get("films").asBoolean()).isFalse();
    }

    @Test
    void aSearchThatFoundNothingCanBeReported() {
        var report = mvc.post().uri(SHOP + "/missed").contentType(MediaType.APPLICATION_JSON);
        assertThat(report.content("{\"q\":\"purple dragon\"}")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(mvc.post().uri(SHOP + "/missed").contentType(MediaType.APPLICATION_JSON).content("{}")).hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void everythingElseIsClosed() {
        assertThat(mvc.get().uri("/api/anything-else")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.post().uri(SHOP + "/products")).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.get().uri("/actuator/env")).hasStatus(HttpStatus.FORBIDDEN);
    }
}
