package app.shop.search;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import app.shop.ShopTest;
import app.shop.catalogue.Catalogue;
import app.shop.search.Ask.Order;
import app.shop.search.Found.Chip;
import app.shop.search.Found.Option;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The search by meaning, with the fake model of the tests, which knows a mug, a bottle and an umbrella. The meaning is
 * asked only where the words alone fall short, and it never stands in the way of the words.
 */
@ShopTest
class MeaningTests {

    @Autowired
    Search search;

    @Autowired
    SearchLog log;

    @Autowired
    FakeSense sense;

    @Autowired
    Catalogue catalogue;

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @AfterEach
    void off() {
        sense.off();
    }

    Found find(String sentence) {
        return in(null, sentence);
    }

    Found in(@Nullable String department, String sentence) {
        return search.find(new Ask(sentence, department, List.of(), Set.of(), false, Order.MATCH, 0, 100));
    }

    List<String> slugs(Found found) {
        return found.hits().stream().map(h -> catalogue.product(h.product()).orElseThrow().slug()).toList();
    }

    String colour(Found.Hit hit) {
        return catalogue.product(hit.product()).orElseThrow().variants().stream().filter(v -> v.id() == hit.variant())
                .findFirst().orElseThrow().colour();
    }

    JsonNode wall(String q) throws Exception {
        var result = mvc.get().uri("/api/shop/products").param("q", q).exchange();
        assertThat(result).hasStatusOk();
        return json.readTree(result.getResponse().getContentAsString(UTF_8));
    }

    @Test
    void hindiThatTheWordsDoNotKnowIsFoundByWhatItMeans() {
        var words = find("पानी की बोतल");
        assertThat(words.total()).isZero();
        assertThat(words.meaning()).isFalse();

        sense.on();
        var found = find("पानी की बोतल");
        assertThat(slugs(found)).containsExactly("steel-bottle-750-ml");
        assertThat(found.total()).isEqualTo(1);
        assertThat(found.meaning()).isTrue();
        assertThat(found.near()).isFalse();
        assertThat(found.leftOut()).as("what the words could not read is still said").isEqualTo(words.leftOut());
        assertThat(slugs(find("चाय का कप"))).containsExactly("chai-mug-320-ml");
    }

    @Test
    void theMeaningKeepsWhatTheWordsUnderstood() {
        var words = find("red छाता");
        assertThat(words.total()).as("everything in red").isGreaterThan(1);

        sense.on();
        var found = find("red छाता");
        assertThat(slugs(found)).containsExactly("wide-umbrella-one-hand-open");
        assertThat(colour(found.hits().getFirst())).isEqualTo("Red");
        assertThat(found.meaning()).isTrue();
        assertThat(found.chips()).extracting(Chip::label).containsExactly("In red");
        assertThat(SearchTests.filter(found, "colour").options()).as("the filters count what the meaning found")
                .extracting(Option::count).containsOnly(1);
    }

    @Test
    void whatTheWordsFindAloneStaysAsItWas() {
        var before = find("red kurta under 900");
        sense.on();
        var after = find("red kurta under 900");
        assertThat(after.meaning()).isFalse();
        assertThat(after.hits()).isEqualTo(before.hits());

        var steel = find("steel बोतल");
        assertThat(steel.leftOut()).containsExactly("बोतल");
        assertThat(slugs(steel)).as("the meaning finds the same, so the words stay").containsExactly("steel-bottle-750-ml");
        assertThat(steel.meaning()).isFalse();
    }

    @Test
    void theMeaningStaysInTheDepartment() {
        sense.on();
        assertThat(slugs(in("carry", "छाता"))).containsExactly("wide-umbrella-one-hand-open");
        var kitchen = in("kitchen", "छाता");
        assertThat(kitchen.total()).isZero();
        assertThat(kitchen.meaning()).isFalse();
    }

    @Test
    void withoutTheModelOrWhileItFailsTheSearchReadsTheWords() {
        assertThat(find("छाता चाहिए").total()).isZero();
        sense.failing();
        var failed = find("छाता चाहिए");
        assertThat(failed.total()).isZero();
        assertThat(failed.meaning()).isFalse();
        assertThat(slugs(find("red kurta under 900"))).containsExactly("cotton-kurta");

        sense.on();
        assertThat(slugs(find("छाता चाहिए"))).containsExactly("wide-umbrella-one-hand-open");
    }

    @Test
    void theOwnerStillHearsOfWordsTheSearchDoesNotKnow() {
        sense.on();
        assertThat(find("पानी की बड़ी बोतल").meaning()).isTrue();
        search.missed("पानी की बड़ी बोतल");
        assertThat(log.missed(100)).anySatisfy(m -> assertThat(m.words()).isEqualTo("पानी की बड़ी बोतल"));
        log.done("पानी की बड़ी बोतल");
    }

    @Test
    void theShopPageSaysWhenTheMeaningFoundIt() throws Exception {
        assertThat(wall("छाता").get("meaning").asBoolean()).isFalse();
        sense.on();
        var wall = wall("छाता");
        assertThat(wall.get("meaning").asBoolean()).isTrue();
        assertThat(wall.get("total").asInt()).isEqualTo(1);
    }
}
