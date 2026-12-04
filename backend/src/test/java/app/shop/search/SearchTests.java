package app.shop.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import app.shop.ShopTest;
import app.shop.catalogue.Catalogue;
import app.shop.catalogue.Product;
import app.shop.platform.Refused;
import app.shop.price.Prices;
import app.shop.search.Ask.Order;
import app.shop.search.Found.Chip;
import app.shop.search.Found.Filter;
import app.shop.search.Found.Option;
import app.shop.stock.Stock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@ShopTest
class SearchTests {

    @Autowired
    Search search;

    @Autowired
    SearchLog log;

    @Autowired
    WordList words;

    @Autowired
    Catalogue catalogue;

    @Autowired
    Prices prices;

    @Autowired
    Stock stock;

    @Autowired
    JdbcClient jdbc;

    Found find(String sentence, String... with) {
        return find(sentence, Order.MATCH, with);
    }

    Found find(String sentence, Order order, String... with) {
        return search.find(new Ask(sentence, null, List.of(with), Set.of(), false, order, 0, 100));
    }

    List<String> slugs(Found found) {
        return found.hits().stream().map(h -> catalogue.product(h.product()).orElseThrow().slug()).toList();
    }

    Product.Variant variant(Found.Hit hit) {
        return catalogue.product(hit.product()).orElseThrow().variants().stream().filter(v -> v.id() == hit.variant()).findFirst().orElseThrow();
    }

    Product.Variant first(String slug) {
        return catalogue.live(slug).orElseThrow().activeVariants().getFirst();
    }

    BigDecimal door(Found.Hit hit) {
        return prices.atTheDoor(prices.now(List.of(hit.variant())).get(hit.variant())).door();
    }

    static Filter filter(Found found, String kind) {
        return found.filters().stream().filter(f -> f.kind().equals(kind)).findFirst().orElseThrow();
    }

    @Test
    void aRedKurtaUnder900() {
        var found = find("red kurta under 900");
        assertThat(slugs(found)).containsExactly("cotton-kurta");
        assertThat(found.near()).isFalse();
        assertThat(variant(found.hits().getFirst()).colour()).isEqualTo("Red");
        assertThat(found.chips()).extracting(Chip::label).containsExactly("In red", "Kurta", "Up to ₹900 at your door");
    }

    @Test
    void wordsSaidAloudAroundAWishAreSkippedQuietly() {
        var plain = find("kitchen");
        for (var spoken : List.of("I wanted some kitchen objects", "hello, kindly show me kitchen items",
                "looking for kitchen things", "need some kitchen stuff")) {
            var found = find(spoken);
            assertThat(slugs(found)).as(spoken).containsExactlyInAnyOrderElementsOf(slugs(plain));
            assertThat(found.leftOut()).as(spoken).isEmpty();
        }
    }

    @Test
    void thePriceIsTheOneAtTheDoor() {
        // The bottle costs 499 and is delivered free. The plant costs 349, with its delivery 398.
        assertThat(slugs(find("plant under 350"))).isEmpty();
        assertThat(slugs(find("plant under 398"))).containsExactly("table-plant-with-clay-pot");
        assertThat(slugs(find("stel water bottle under 500 for gym"))).containsExactly("steel-bottle-750-ml");
    }

    @Test
    void giftsForAPerson() {
        var found = find("Gift for my mother under 1000");
        assertThat(slugs(found)).contains("cotton-kurta", "chai-mug-320-ml").doesNotContain("wooden-toy-train", "iron-kadhai-24-cm");
        assertThat(found.hits()).allSatisfy(h -> assertThat(door(h)).isLessThanOrEqualTo(new BigDecimal("1000")));
        assertThat(slugs(find("toy for a 4 year old"))).containsExactly("wooden-toy-train");
        assertThat(slugs(find("something for rainy days"))).containsExactlyInAnyOrder("wide-umbrella-one-hand-open", "rainproof-backpack-24-l");
    }

    @Test
    void wordsOfTheDescriptionCountToo() {
        assertThat(slugs(find("warm light"))).containsExactly("reading-lamp-warm-light");
        assertThat(slugs(find("induction"))).containsExactly("iron-kadhai-24-cm");
    }

    @Test
    void whenNothingFitsTheClosestAreShownAndSaidToBe() {
        var found = find("green kurta");
        assertThat(found.near()).isTrue();
        assertThat(slugs(found)).contains("cotton-kurta");
        var dear = find("kurta under 100");
        assertThat(slugs(dear)).as("a price is never given up").isEmpty();
        assertThat(dear.total()).isZero();
        assertThat(slugs(find("xyzzy"))).isEmpty();
    }

    @Test
    void sentencesWithoutMeaningShowEverything() {
        assertThat(slugs(find(""))).hasSize(12);
        assertThat(slugs(find("something for my"))).hasSize(12);
    }

    @Test
    void aChipCanBeTakenAway() {
        var all = search.find(new Ask("red kurta under 900", null, List.of(), Set.of("colour:red"), false, Order.MATCH, 0, 100));
        assertThat(all.chips()).extracting(Chip::key).containsExactly("word:kurta", "price:-900");
        assertThat(variant(all.hits().getFirst()).colour()).isEqualTo("Yellow");
    }

    @Test
    void filtersAreTheSameChips() {
        var found = find("", "colour:red", "price:-700");
        assertThat(found.hits()).isNotEmpty().allSatisfy(h -> {
            assertThat(variant(h).colour()).isEqualTo("Red");
            assertThat(door(h)).isLessThanOrEqualTo(new BigDecimal("700"));
        });
        assertThat(found.chips()).extracting(Chip::key).containsExactly("colour:red", "price:-700");
        assertThat(found.chips()).noneMatch(Chip::word);
        assertThat(filter(found, "colour").options()).filteredOn(Option::on).extracting(Option::label).containsExactly("Red");
        assertThat(slugs(find("", "size:8"))).containsExactly("everyday-shoes");
        assertThat(slugs(find("", "size:8", "size:M"))).as("of several sizes, one is enough").containsExactly("everyday-shoes", "cotton-kurta");
        assertThat(slugs(find("", "nonsense", "word:kurta", "price:abc", "size:"))).as("what is no filter is ignored").hasSize(12);
    }

    @Test
    void aPickedPriceReplacesTheTypedOne() {
        var found = find("kurta under 100", "price:-1000");
        assertThat(found.chips()).extracting(Chip::key).containsExactly("word:kurta", "price:-1000");
        assertThat(slugs(found)).containsExactly("cotton-kurta");
    }

    @Test
    void everyCountIsWhatAPersonGets() {
        for (var sentence : List.of("", "gift", "gift for mother", "kurta", "for college")) {
            for (var filter : find(sentence).filters()) {
                for (var option : filter.options()) {
                    assertThat(find(sentence, option.key()).total()).as(sentence + " with " + option.key()).isEqualTo(option.count());
                }
            }
        }
    }

    @Test
    void theCountryOfOriginCanAlwaysBeFilteredAndSorted() {
        for (var sentence : List.of("", "kurta", "gift for my father")) {
            assertThat(filter(find(sentence), "origin").options()).extracting(Option::label).containsExactly("Made in India");
        }
        assertThat(slugs(find("", Order.ORIGIN))).hasSize(12);
        assertThat(slugs(find("", "origin:india"))).hasSize(12);
        assertThat(slugs(find("", "origin:germany"))).isEmpty();
    }

    @Test
    void sorting() {
        assertThat(find("", Order.PRICE).hits()).extracting(this::door).isSortedAccordingTo(Comparator.naturalOrder());
        assertThat(slugs(find("", Order.FAST))).startsWith("wide-umbrella-one-hand-open").endsWith("fitness-watch");
        assertThat(slugs(find("cheapest gift"))).startsWith("chai-mug-320-ml");
    }

    @Test
    void pages() {
        var first = search.find(new Ask("", null, List.of(), Set.of(), false, Order.MATCH, 0, 5));
        var last = search.find(new Ask("", null, List.of(), Set.of(), false, Order.MATCH, 10, 5));
        assertThat(first.hits()).hasSize(5);
        assertThat(last.hits()).hasSize(2);
        assertThat(first.total()).isEqualTo(last.total()).isEqualTo(12);
    }

    @Test
    void departmentsStayWhileSearching() {
        var found = search.find(new Ask("gift", "kitchen", List.of(), Set.of(), false, Order.MATCH, 0, 100));
        assertThat(found.hits()).hasSize(3).allSatisfy(h ->
                assertThat(catalogue.product(h.product()).orElseThrow().category().slug()).isEqualTo("kitchen"));
    }

    @Test
    void aNewPriceIsOnTheShelfAtOnce() {
        var lamp = first("reading-lamp-warm-light");
        var before = prices.now(List.of(lamp.id())).get(lamp.id());
        assertThat(slugs(find("lamp under 1000"))).isEmpty();
        prices.set(lamp.id(), new BigDecimal("950.00"));
        try {
            assertThat(slugs(find("lamp under 1000"))).containsExactly("reading-lamp-warm-light");
        } finally {
            prices.set(lamp.id(), before);
        }
        assertThat(slugs(find("lamp under 1000"))).isEmpty();
    }

    @Test
    void whatIsSoldOutComesLast() {
        var umbrella = catalogue.live("wide-umbrella-one-hand-open").orElseThrow();
        var left = stock.left(umbrella.variants().stream().map(Product.Variant::id).toList());
        left.keySet().forEach(v -> stock.set(v, 0));
        try {
            assertThat(slugs(find(""))).endsWith("wide-umbrella-one-hand-open");
            assertThat(slugs(find("", Order.PRICE))).endsWith("wide-umbrella-one-hand-open");
        } finally {
            left.forEach(stock::set);
        }
        assertThat(slugs(find(""))).startsWith("wide-umbrella-one-hand-open");
    }

    @Test
    void theOwnerTeachesTheSearchANewWord() {
        assertThat(find("chhatariya").chips()).isEmpty();
        long id = words.save(new Meaning(0, Kind.WORD, "Umbrella", "", List.of("Chhatariya ", "gamcha umbrella")));
        try {
            assertThat(slugs(find("chhatariya"))).containsExactly("wide-umbrella-one-hand-open");
            assertThatThrownBy(() -> words.save(new Meaning(0, Kind.WORD, "bag", "", List.of("chhatariya"))))
                    .isInstanceOf(Refused.class).hasMessageContaining("already in another line");
            assertThatThrownBy(() -> words.save(new Meaning(0, Kind.PRICE, "500", "", List.of("five"))))
                    .isInstanceOf(Refused.class);
            words.save(new Meaning(id, Kind.WORD, "umbrella", "Umbrella", List.of("chhatariya", "chhatariyan")));
            assertThat(find("chhatariyan").chips()).extracting(Chip::label).containsExactly("Umbrella");
        } finally {
            words.remove(id);
        }
        assertThat(slugs(find("chhatariya"))).doesNotContain("cotton-kurta");
    }

    @Test
    void whatWasNotFoundIsRememberedWithoutThePerson() {
        search.missed("Kurta  from the XYZZY, shop");
        search.missed("kurta from the xyzzy shop");
        assertThat(log.missed(100)).filteredOn(m -> m.words().equals("kurta from the xyzzy shop")).singleElement()
                .satisfies(m -> {
                    assertThat(m.times()).isEqualTo(2);
                    assertThat(m.leftOut()).isEqualTo("xyzzy");
                });
        int before = log.missed(100).size();
        search.missed("xyzzy me@example.com");
        search.missed("xyzzy call 98765 43210");
        search.missed("xyzzy ".repeat(40));
        search.missed(" ");
        search.missed("red kurta under 900");
        assertThat(log.missed(100)).hasSize(before);
        log.done("kurta from the xyzzy shop");
        assertThat(log.missed(100)).hasSize(before - 1);
    }

    @Test
    @Transactional
    void aFullListMakesRoomByForgettingTheOldestSearchThatCameOnlyOnce() {
        int last = SearchLog.MOST_LINES - jdbc.sql("select count(*) from search_log").query(Integer.class).single();
        // the list fills up with searches of long ago; the oldest of all came three times
        jdbc.sql("""
                insert into search_log (words, times, last_at)
                select 'xyzzy filler ' || n, case when n = :last then 3 else 1 end,
                       now() - interval '30 days' - n * interval '1 minute'
                from generate_series(1, :last) n
                """).param("last", last).update();

        search.missed("xyzzy plugh");
        assertThat(lines("xyzzy plugh")).isOne();
        assertThat(lines("xyzzy filler " + (last - 1))).isZero();
        assertThat(lines("xyzzy filler " + last)).isOne();
        assertThat(jdbc.sql("select count(*) from search_log").query(Integer.class).single())
                .isEqualTo(SearchLog.MOST_LINES);

        // when every search came more than once, a new one waits until the owner has dealt with some
        jdbc.sql("update search_log set times = 2").update();
        search.missed("xyzzy frobozz");
        assertThat(lines("xyzzy frobozz")).isZero();
        assertThat(jdbc.sql("select count(*) from search_log").query(Integer.class).single())
                .isEqualTo(SearchLog.MOST_LINES);
    }

    private int lines(String words) {
        return jdbc.sql("select count(*) from search_log where words = :w").param("w", words).query(Integer.class)
                .single();
    }
}
