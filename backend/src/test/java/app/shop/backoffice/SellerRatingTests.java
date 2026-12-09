package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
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
import app.shop.backoffice.Forms.CommissionText;
import app.shop.backoffice.Forms.LabelText;
import app.shop.backoffice.Forms.PriceText;
import app.shop.backoffice.Forms.ProductText;
import app.shop.backoffice.Forms.StateText;
import app.shop.backoffice.Forms.StockText;
import app.shop.backoffice.Forms.TaxText;
import app.shop.backoffice.Forms.VariantText;
import app.shop.backoffice.Forms.Variants;
import app.shop.sellers.Sellers;
import app.shop.staff.Role;
import app.shop.staff.SignedIn;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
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
 * Buyers rate another seller: only an account that received something it ordered from them, 1 to 5 stars, which it
 * changes or takes back, and shoppers see how many rated them and the average, never who. Every test is undone after
 * it, the commission too.
 */
@ShopTest
@Transactional
class SellerRatingTests {

    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Test Buyer", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");
    private static final String NOT_YET = "You can rate a seller once something you ordered from them was delivered"
            + " to you.";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Sellers sellers;

    @Autowired
    Stock stock;

    Admin owner;
    long sellerRow;
    long variant;
    String slug;

    @BeforeEach
    void aSellerWithAProductOnSale() {
        owner = Admin.owner(mvc, json, jdbc);
        long department = owner.get("/departments").get(0).get("id").asLong();
        var phone = "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
        long application = sellers.apply("+91" + phone, "rated" + phone + "@example.com", SellerPanelTests.form()).id();
        owner.post("/sellers/" + application + "/approve", Map.of());
        var approved = sellers.find(application).orElseThrow();
        sellerRow = approved.sellerId();
        var seller = Admin.seller(mvc, json, jdbc, SignedIn.of(jdbc, approved.account()));
        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("5")));
        seller.put("/me/contact", SellerPanelTests.contact());

        var text = new ProductText(0, department, "Zqs brass diya", "Hand-cast, for the evening lamp.",
                List.of("Hand-cast"), 2, 7,
                new LabelText("India", "Lamp", "1 piece", "maker", "Zqs Metal Works", "2 Test Lane, Moradabad 244001",
                        null, "", "Zqs Care", "2 Test Lane, Moradabad 244001", "1800 123 4567", "care@test.invalid"),
                new TaxText("", null), List.of());
        long id = seller.post("/products", ProductAdminTests.taxed(text, "", "18")).get("id").asLong();
        variant = seller.put("/products/" + id + "/variants", new Variants(List.of(new VariantText(0,
                "ZQS-" + UUID.randomUUID().toString().substring(0, 8), "Orange", "#ff8800", "",
                new BigDecimal("499"))))).get("variants").get(0).get("id").asLong();
        seller.put("/prices/" + variant, new PriceText(new BigDecimal("399")));
        seller.put("/stock/" + variant, new StockText(9));
        seller.upload("/products/" + id + "/photos", Admin.photo(Color.ORANGE), Map.of("colour", "orange"));
        slug = seller.put("/products/" + id + "/state", new StateText("live")).get("slug").asString();
    }

    @Test
    void onlyABuyerWhoReceivedSomethingRatesTheSeller() {
        var nobody = new Browser();
        // a guest has nobody to rate, and rates nobody
        assertThat(read(nobody.get("/api/shop/ratings"))).isEmpty();
        assertThat(refused(nobody.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 5)), "phone"))
                .isEqualTo("Please sign in first, with the mobile number of your order.");
        // nobody rated them yet
        assertThat(rating(sellerPage())).isEqualTo("0 0.0");
        assertThat(rating(product().get("seller"))).isEqualTo("0 0.0");

        var buyer = new Browser();
        buyer.add(variant, 1);
        var number = buyer.buy(phone());
        // on its way: not yet
        assertThat(read(buyer.get("/api/shop/ratings"))).isEmpty();
        assertThat(refused(buyer.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 4)), "stars"))
                .isEqualTo(NOT_YET);

        deliver(number);
        var toRate = read(buyer.get("/api/shop/ratings"));
        assertThat(toRate).hasSize(1);
        assertThat(toRate.get(0).get("seller").asLong()).isEqualTo(sellerRow);
        assertThat(toRate.get(0).get("name").asString()).isEqualTo(product().get("seller").get("name").asString());
        assertThat(toRate.get(0).hasNonNull("stars")).isFalse();

        // 0 or 6 stars, or none, are not stars
        for (var wrong : List.of(Map.of("stars", 0), Map.of("stars", 6), Map.<String, Object>of())) {
            assertThat(refused(buyer.put("/api/shop/ratings/" + sellerRow, wrong), "stars"))
                    .isEqualTo("Please choose from 1 to 5 stars.");
        }

        var rated = read(buyer.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 4)));
        assertThat(rated.get("stars").asInt()).isEqualTo(4);
        assertThat(rating(sellerPage())).isEqualTo("1 4.0");
        assertThat(rating(product().get("seller"))).isEqualTo("1 4.0");

        // a second buyer: the average, to one decimal, and never who rated
        var other = new Browser();
        other.add(variant, 1);
        deliver(other.buy(phone()));
        read(other.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 1)));
        var page = sellerPage();
        assertThat(rating(page)).isEqualTo("2 2.5");
        assertThat(page.toString()).doesNotContain("Test Buyer");

        // changed, the same again, then taken back twice
        var changedAt = changedAt(buyer);
        read(buyer.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 5)));
        assertThat(rating(sellerPage())).isEqualTo("2 3.0");
        var once = changedAt(buyer);
        assertThat(once).isNotNull();
        read(buyer.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 5)));
        assertThat(changedAt(buyer)).isEqualTo(once);
        assertThat(changedAt).isNotNull();

        var left = read(buyer.delete("/api/shop/ratings/" + sellerRow));
        assertThat(left.get(0).hasNonNull("stars")).isFalse();
        read(buyer.delete("/api/shop/ratings/" + sellerRow));
        assertThat(rating(sellerPage())).isEqualTo("1 1.0");

        // the seller sees how they are rated on their own page
        var approved = sellers.find(application()).orElseThrow();
        var seller = Admin.seller(mvc, json, jdbc, SignedIn.of(jdbc, approved.account()));
        assertThat(rating(seller.get("/me"))).isEqualTo("1 1.0");
    }

    @Test
    void theShopsOwnProductsHaveReviewsAndTheShopIsNotRated() {
        long shop = jdbc.sql("select min(id) from seller").query(Long.class).single();
        long mug = read(mvc.get().uri("/api/shop/products/chai-mug-320-ml").exchange()).get("choices").get(0)
                .get("id").asLong();
        stock.set(mug, 50);
        var buyer = new Browser();
        buyer.add(mug, 1);
        deliver(buyer.buy(phone()));
        assertThat(read(buyer.get("/api/shop/ratings"))).isEmpty();
        assertThat(refused(buyer.put("/api/shop/ratings/" + shop, Map.of("stars", 5)), "stars")).isEqualTo(NOT_YET);
        assertThat(read(mvc.get().uri("/api/shop/products/chai-mug-320-ml").exchange()).get("seller")
                .hasNonNull("rating")).isFalse();
        // nor is a seller the buyer never bought from
        assertThat(refused(buyer.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 5)), "stars"))
                .isEqualTo(NOT_YET);
    }

    @Test
    void theRatingsAreInTheFileOfYourDataAndGoWithTheAccount() {
        var phone = phone();
        var buyer = new Browser();
        buyer.add(variant, 1);
        deliver(buyer.buy(phone));
        read(buyer.put("/api/shop/ratings/" + sellerRow, Map.of("stars", 3)));

        var kept = read(buyer.get("/api/shop/account/data")).get("sellerRatings");
        assertThat(kept).hasSize(1);
        assertThat(kept.get(0).get("seller").asString()).isEqualTo(product().get("seller").get("name").asString());
        assertThat(kept.get(0).get("stars").asInt()).isEqualTo(3);

        read(buyer.post("/api/shop/account/delete/code", Map.of()));
        read(buyer.post("/api/shop/account/delete", Map.of("code", newest(SIGN_IN_CODE, phone))));
        assertThat(jdbc.sql("select count(*) from seller_rating where seller_id = :id").param("id", sellerRow)
                .query(Long.class).single()).isZero();
        assertThat(rating(sellerPage())).isEqualTo("0 0.0");
    }

    // ----

    private long application() {
        return jdbc.sql("select id from seller_application where seller_id = :id").param("id", sellerRow)
                .query(Long.class).single();
    }

    /** How many rated, and the average, as "2 2.5". */
    private static String rating(JsonNode holder) {
        var r = holder.get("rating");
        return r.get("ratings").asInt() + " " + "%.1f".formatted(r.get("average").asDouble());
    }

    private JsonNode sellerPage() {
        return read(mvc.get().uri("/api/shop/sellers/" + sellerRow).exchange());
    }

    private JsonNode product() {
        return read(mvc.get().uri("/api/shop/products/" + slug).exchange());
    }

    private @Nullable OffsetDateTime changedAt(Browser buyer) {
        return jdbc.sql("select changed_at from seller_rating r join customer c on c.id = r.customer_id"
                + " where r.seller_id = :seller and c.phone = :phone").param("seller", sellerRow)
                .param("phone", buyer.phone).query(OffsetDateTime.class).optional().orElse(null);
    }

    /** Packed, handed to the courier, out and delivered. */
    private void deliver(String number) {
        var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
        var path = "/orders/" + number;
        packer.post(path + "/packed", Map.of());
        packer.post(path + "/shipped", Map.of("courier", "Delhivery", "tracking",
                "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
    }

    private String newest(Pattern code, String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        return Admin.each(read(answer).get("texts")).map(t -> t.get("body").asString()).map(code::matcher)
                .filter(Matcher::matches).findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    private String refused(MvcTestResult answer, String field) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var message = body(answer).path("fields").path(field);
        assertThat(message.isMissingNode()).as("a message for %s in %s", field, body(answer)).isFalse();
        return message.asString();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer.getResponse().getStatus()).as("%s", text(answer)).isEqualTo(HttpStatus.OK.value());
        return body(answer);
    }

    private JsonNode body(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String text(MvcTestResult answer) {
        return new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** A browser of its own, which buys, confirms with the code and signs in with the number. */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());
        private String phone = "";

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

        void add(long variant, int quantity) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        String buy(String phone) {
            this.phone = "+91" + phone;
            var cart = read(get("/api/shop/cart"));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            var placed = read(post("/api/shop/orders", form));
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", newest(ORDER_CODE, phone))));
            }
            assertThat(post("/api/shop/sign-in/code", Map.of("phone", phone))).hasStatusOk();
            assertThat(post("/api/shop/sign-in", Map.of("phone", phone, "code", newest(SIGN_IN_CODE, phone))))
                    .hasStatusOk();
            return number;
        }

        MvcTestResult get(String path) {
            return send(mvc.get().uri(path));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        MvcTestResult put(String path, Map<String, ?> body) {
            return send(mvc.put().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        MvcTestResult delete(String path) {
            return send(mvc.delete().uri(path));
        }
    }
}
