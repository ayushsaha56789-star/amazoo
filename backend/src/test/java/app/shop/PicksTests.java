package app.shop;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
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
 * Other things to look at, next to a product and next to the cart: what the shop's team chose to go well with it, what
 * at least 3 different shoppers bought in one order with it, and more of its department. Each test hides the orders
 * that other tests left behind and takes away what the sample shop chose to go with its products, and makes its own;
 * as each test is one transaction, all of that comes back at its end.
 */
@ShopTest
@Transactional
class PicksTests {

    private static final String SHOP = "/api/shop";
    private static final String MUG = "chai-mug-320-ml";
    private static final String BOTTLE = "steel-bottle-750-ml";
    private static final String KADHAI = "iron-kadhai-24-cm";
    private static final String UMBRELLA = "wide-umbrella-one-hand-open";
    private static final String BACKPACK = "rainproof-backpack-24-l";
    private static final String HEADPHONES = "wireless-headphones";
    private static final String WATCH = "fitness-watch";
    private static final String LAMP = "reading-lamp-warm-light";
    private static final String TRAIN = "wooden-toy-train";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void withoutTheOrdersOfOtherTestsNorTheSamplesChoices() {
        jdbc.sql("update orders set hidden_at = now() where hidden_at is null").update();
        jdbc.sql("delete from goes_with").update();
    }

    @Test
    void whatTheTeamChoseComesFirstThenWhatShoppersBoughtThenTheDepartment() {
        choose(HEADPHONES, BACKPACK, WATCH, MUG);
        for (int i = 0; i < 3; i++) {
            order("+91980000005" + i, "delivered", 2, HEADPHONES, WATCH, LAMP);
        }
        order("+919800000059", "delivered", 2, HEADPHONES, WATCH);
        // what is in an earlier row is not in a later one, so the department has nothing left to show
        assertThat(rows(product(HEADPHONES))).containsExactly(
                "CHOSEN Goes well with this: " + BACKPACK + ", " + WATCH + ", " + MUG,
                "TOGETHER Often bought with this: " + LAMP);
        choose(HEADPHONES, BACKPACK, MUG);
        assertThat(rows(product(HEADPHONES))).containsExactly(
                "CHOSEN Goes well with this: " + BACKPACK + ", " + MUG,
                "TOGETHER Often bought with this: " + WATCH + ", " + LAMP);
        choose(WATCH, MUG);
        assertThat(rows(product(WATCH))).containsExactly(
                "CHOSEN Goes well with this: " + MUG,
                "TOGETHER Often bought with this: " + HEADPHONES + ", " + LAMP);

        // a product alone in its department, and nothing bought with it: what goes with it is all there is
        assertThat(rows(product(TRAIN))).isEmpty();
        choose(TRAIN, BOTTLE, LAMP);
        assertThat(rows(product(TRAIN))).containsExactly("CHOSEN Goes well with this: " + BOTTLE + ", " + LAMP);

        // only what can be bought now; the list stays as the team made it, for when they can be bought again
        stop(BOTTLE);
        jdbc.sql("""
                update stock set quantity = 0
                where variant_id in (select v.id from product_variant v join product p on p.id = v.product_id
                                     where p.slug = :slug)
                """).param("slug", LAMP).update();
        assertThat(rows(product(TRAIN))).isEmpty();
        assertThat(jdbc.sql("select count(*) from goes_with g join product p on p.id = g.product_id where p.slug = :slug")
                .param("slug", TRAIN).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void nextToTheCartComesWhatGoesWithItsThingsTheNewestFirst() {
        choose(MUG, LAMP, UMBRELLA, KADHAI);
        choose(UMBRELLA, WATCH, LAMP, MUG);
        var browser = new Browser();
        var mug = variant(MUG);
        browser.put(mug, 1);
        assertThat(rows(browser.picks())).containsExactly(
                "CHOSEN Goes well with what is in your cart: " + LAMP + ", " + UMBRELLA + ", " + KADHAI,
                "DEPARTMENT More in Kitchen: " + BOTTLE);

        // the umbrella is newer, so what goes with it comes first; what is in the cart is not shown
        browser.put(variant(UMBRELLA), 1);
        jdbc.sql("update cart_line set added_at = added_at - interval '1 minute' where variant_id = :v")
                .param("v", mug).update();
        assertThat(rows(browser.picks())).containsExactly(
                "CHOSEN Goes well with what is in your cart: " + WATCH + ", " + LAMP + ", " + KADHAI,
                "DEPARTMENT More in Carry: " + BACKPACK);
    }

    @Test
    void withoutOrdersAProductShowsMoreOfItsDepartment() {
        var mug = read(mvc.get().uri(SHOP + "/products/" + MUG + "/picks").exchange());
        assertThat(rows(mug)).containsExactly("DEPARTMENT More in Kitchen: " + BOTTLE + ", " + KADHAI);
        assertThat(mug.get("rows").get(0).get("cards")).allSatisfy(card -> {
            assertThat(card.get("soldOut").asBoolean()).isFalse();
            assertThat(card.get("price").get("door").asString()).isNotBlank();
            assertThat(card.get("picture").get("alt").asString()).isNotBlank();
        });
        // the toy train is all there is of its department
        assertThat(rows(product("wooden-toy-train"))).isEmpty();
        assertThat(mvc.get().uri(SHOP + "/products/nothing-here/picks")).hasStatus(HttpStatus.NOT_FOUND);
        stop(MUG);
        assertThat(mvc.get().uri(SHOP + "/products/" + MUG + "/picks")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void whatThreeDifferentShoppersBoughtWithItComesFirst() {
        order("+919800000001", "delivered", 3, MUG, UMBRELLA);
        order("+919800000002", "confirmed", 1, MUG, UMBRELLA);
        // the same number again counts once; waiting, cancelled, not delivered, too old or hidden counts not at all
        order("+919800000001", "delivered", 10, MUG, UMBRELLA);
        order("+919800000003", "waiting", 0, MUG, UMBRELLA);
        order("+919800000004", "cancelled", 2, MUG, UMBRELLA);
        order("+919800000005", "back", 5, MUG, UMBRELLA);
        order("+919800000006", "delivered", 366, MUG, UMBRELLA);
        var hidden = order("+919800000007", "delivered", 4, MUG, UMBRELLA);
        jdbc.sql("update orders set hidden_at = now() where id = :id").param("id", hidden).update();
        assertThat(rows(product(MUG))).containsExactly("DEPARTMENT More in Kitchen: " + BOTTLE + ", " + KADHAI);

        order("+919800000008", "shipped", 2, MUG, UMBRELLA);
        assertThat(rows(product(MUG))).containsExactly("TOGETHER Often bought with this: " + UMBRELLA,
                "DEPARTMENT More in Kitchen: " + BOTTLE + ", " + KADHAI);
        assertThat(rows(product(UMBRELLA))).containsExactly("TOGETHER Often bought with this: " + MUG,
                "DEPARTMENT More in Carry: " + BACKPACK);

        // those of the most shoppers first, and what is in the first row is not in the second
        for (int i = 0; i < 5; i++) {
            order("+91980000002" + i, "delivered", 20 + i, MUG, HEADPHONES);
        }
        for (int i = 0; i < 4; i++) {
            order("+91980000003" + i, "out", 1, BOTTLE, MUG);
        }
        assertThat(rows(product(MUG))).containsExactly(
                "TOGETHER Often bought with this: " + HEADPHONES + ", " + BOTTLE + ", " + UMBRELLA,
                "DEPARTMENT More in Kitchen: " + KADHAI);

        // only what can be bought now
        jdbc.sql("""
                update stock set quantity = 0
                where variant_id in (select v.id from product_variant v join product p on p.id = v.product_id
                                     where p.slug = :slug)
                """).param("slug", HEADPHONES).update();
        stop(BOTTLE);
        assertThat(rows(product(MUG))).containsExactly("TOGETHER Often bought with this: " + UMBRELLA,
                "DEPARTMENT More in Kitchen: " + KADHAI);
    }

    @Test
    void nextToTheCartComesWhatOthersBoughtWithWhatIsInIt() {
        for (int i = 0; i < 3; i++) {
            order("+91980000004" + i, "delivered", 7, MUG, UMBRELLA);
        }
        var browser = new Browser();
        // a browser without a cart has none, and gets no cookie for asking
        var none = browser.send(mvc.get().uri(SHOP + "/cart/picks"));
        assertThat(rows(read(none))).isEmpty();
        assertThat(none.getResponse().getCookies()).isEmpty();

        var mug = variant(MUG);
        browser.put(mug, 1);
        assertThat(rows(browser.picks())).containsExactly(
                "TOGETHER Often bought with what is in your cart: " + UMBRELLA,
                "DEPARTMENT More in Kitchen: " + BOTTLE + ", " + KADHAI);

        // what is in the cart is not shown again, and the department is the one of the newest thing in it
        var umbrella = variant(UMBRELLA);
        browser.put(umbrella, 1);
        jdbc.sql("update cart_line set added_at = added_at - interval '1 minute' where variant_id = :v")
                .param("v", mug).update();
        assertThat(rows(browser.picks())).containsExactly("DEPARTMENT More in Carry: " + BACKPACK);

        browser.put(mug, 0);
        browser.put(umbrella, 0);
        assertThat(rows(browser.picks())).isEmpty();
    }

    /** A browser that keeps the cookies it is given. */
    private final class Browser {

        private final Map<String, Cookie> cookies = new LinkedHashMap<>();

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : cookies.values()) {
                request = request.cookie(cookie);
            }
            var answer = request.exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                cookies.put(cookie.getName(), cookie);
            }
            return answer;
        }

        void put(long variant, int quantity) {
            read(send(mvc.put().uri(SHOP + "/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        JsonNode picks() {
            return read(send(mvc.get().uri(SHOP + "/cart/picks")));
        }
    }

    /** What the team chose to go with a product, in this order, in place of what it had. */
    private void choose(String slug, String... others) {
        jdbc.sql("delete from goes_with where product_id = (select id from product where slug = :slug)")
                .param("slug", slug).update();
        for (int i = 0; i < others.length; i++) {
            jdbc.sql("""
                    insert into goes_with (product_id, other_id, position)
                    values ((select id from product where slug = :slug), (select id from product where slug = :other),
                            :at)
                    """).param("slug", slug).param("other", others[i]).param("at", i).update();
        }
    }

    private JsonNode product(String slug) {
        return read(mvc.get().uri(SHOP + "/products/" + slug + "/picks").exchange());
    }

    /** Each row as its reason, its title and the products of its cards, in their order. */
    private static List<String> rows(JsonNode picks) {
        return picks.get("rows").valueStream()
                .map(row -> row.get("reason").asString() + " " + row.get("title").asString() + ": "
                        + row.get("cards").valueStream().map(card -> card.get("slug").asString()).collect(joining(", ")))
                .toList();
    }

    /**
     * An order of a number, in a state, placed so many days ago, of one of each product, in its first kind. Its money
     * and address are made up: only who bought what, and when, counts here.
     */
    private long order(String phone, String status, int daysAgo, String... slugs) {
        long id = jdbc.sql("""
                insert into orders (number, key, owner, phone, name, house, city, state, pin, items, delivery, total,
                                    arrives_on, status, until, placed_at, confirmed_at, cancelled_by)
                values ((select coalesce(max(number), 100000000) + 1 from orders), gen_random_uuid(), gen_random_uuid(),
                        :phone, 'Asha Rao', 'Flat 12', 'Bengaluru', 'Karnataka', '560001', 100, 0, 100, current_date,
                        :status, now(), now() - make_interval(days => :days),
                        case when :status <> 'waiting' then now() - make_interval(days => :days) end,
                        case when :status = 'cancelled' then 'shopper' end)
                returning id
                """)
                .param("phone", phone).param("status", status).param("days", daysAgo)
                .query(Long.class).single();
        for (int i = 0; i < slugs.length; i++) {
            jdbc.sql("""
                    insert into order_item (order_id, position, variant_id, slug, name, sku, quantity, price, return_days)
                    select :order, :position, v.id, p.slug, p.name, v.sku, 1, 100, 7
                    from product_variant v join product p on p.id = v.product_id
                    where p.slug = :slug
                    order by v.position, v.id
                    limit 1
                    """)
                    .param("order", id).param("position", i).param("slug", slugs[i]).update();
        }
        return id;
    }

    /** The first kind of a product. */
    private long variant(String slug) {
        return jdbc.sql("""
                select v.id from product_variant v join product p on p.id = v.product_id
                where p.slug = :slug
                order by v.position, v.id
                limit 1
                """).param("slug", slug).query(Long.class).single();
    }

    private void stop(String slug) {
        jdbc.sql("update product set state = 'stopped' where slug = :slug").param("slug", slug).update();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }
}
