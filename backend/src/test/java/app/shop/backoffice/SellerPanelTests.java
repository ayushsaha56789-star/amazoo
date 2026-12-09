package app.shop.backoffice;

import static app.shop.backoffice.Admin.each;
import static app.shop.backoffice.Admin.strings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PUT;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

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
import app.shop.sellers.Checks;
import app.shop.sellers.Sellers;
import app.shop.staff.ActivityLog;
import app.shop.staff.SignedIn;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * An approved seller's own products, prices and stock on the admin website: what they may see and change, and when
 * their products are on sale. Every test is undone after it, the commission too.
 */
@ShopTest
@Transactional
class SellerPanelTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Sellers sellers;

    @Autowired
    ActivityLog log;

    Admin owner;
    Admin seller;
    long application;
    long sellerRow;
    long department;

    @BeforeEach
    void anApprovedSeller() {
        owner = Admin.owner(mvc, json, jdbc);
        department = owner.get("/departments").get(0).get("id").asLong();
        var phone = "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
        application = sellers.apply("+91" + phone, "panel" + phone + "@example.com", form()).id();
        owner.post("/sellers/" + application + "/approve", Map.of());
        var approved = sellers.find(application).orElseThrow();
        sellerRow = approved.sellerId();
        seller = Admin.seller(mvc, json, jdbc, SignedIn.of(jdbc, approved.account()));
    }

    @Test
    void aSellerMakesAProductOfTheirOwnThatWaitsForTheCommission() {
        // a new seller starts with an empty form, never with the words of the shop's last product
        assertThat(seller.get("/products/new").get("label").get("makerName").asString()).isEmpty();
        var made = seller.post("/products", text("Zqs copper kadhai", 0));
        long id = made.get("id").asLong();
        assertThat(made.get("state").asString()).isEqualTo("draft");
        assertThat(made.get("seller").asString()).isEqualTo(shownName());
        assertThat(jdbc.sql("select seller_id from product where id = :id").param("id", id).query(Long.class).single())
                .isEqualTo(sellerRow);
        // a seller invoices with GST: the rate is needed before it goes on sale
        assertThat(strings(made.get("missing"))).contains("at least one size or colour", "a photo", "the GST rate");

        int version = made.get("text").get("version").asInt();
        seller.put("/products/" + id, taxed(text("Zqs copper kadhai", version)));
        long variant = seller.put("/products/" + id + "/variants", orange()).get("variants").get(0).get("id").asLong();
        assertThat(seller.refused(PUT, "/prices/" + variant, new PriceText(new BigDecimal("1500")), "price"))
                .startsWith("The price can be at most the MRP");
        seller.put("/prices/" + variant, new PriceText(new BigDecimal("1099")));
        assertThat(seller.put("/stock/" + variant, new StockText(5)).get("left").asInt()).isEqualTo(5);
        var photographed = seller.upload("/products/" + id + "/photos", Admin.photo(Color.ORANGE),
                Map.of("colour", "orange"));
        assertThat(photographed.get("missing")).isEmpty();

        var live = seller.put("/products/" + id + "/state", new StateText("live"));
        assertThat(live.get("state").asString()).isEqualTo("live");
        // the commission is not set: the product waits, and the page says why
        assertThat(live.get("notOnSale").asString()).startsWith("Amazoo has not set its commission yet")
                .contains("goes on sale by itself");
        var slug = live.get("slug").asString();
        assertThat(mvc.get().uri("/api/shop/products/" + slug)).hasStatus(HttpStatus.NOT_FOUND);

        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("4.25")));
        assertThat(seller.get("/products/" + id).hasNonNull("notOnSale")).isFalse();
        assertThat(mvc.get().uri("/api/shop/products/" + slug)).hasStatusOk();

        // what the seller did is in the log, as their own work
        assertThat(log.read(null, "product", id, null)).extracting(e -> e.sentence())
                .contains("Added the product “Zqs copper kadhai”.", "Put “Zqs copper kadhai” on sale.");

        // the shop's staff see the product with its seller, and can keep the list to one seller
        var all = owner.get("/products?q=zqs");
        assertThat(each(all.get("rows")).map(r -> r.get("seller").asString())).containsExactly(shownName());
        assertThat(each(all.get("sellers")).map(s -> s.get("name").asString())).contains("Amazoo", shownName());
        assertThat(owner.get("/products?seller=" + sellerRow).get("rows").size()).isEqualTo(1);
        long shop = jdbc.sql("select min(id) from seller").query(Long.class).single();
        assertThat(each(owner.get("/products?seller=" + shop + "&q=zqs").get("rows"))).isEmpty();

        // the commission taken away: nothing of other sellers is on sale, the shop's own products stay
        owner.put("/shop-details/commission", new CommissionText(null));
        assertThat(mvc.get().uri("/api/shop/products/" + slug)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/api/shop/products/chai-mug-320-ml")).hasStatusOk();
    }

    @Test
    void aSellerSeesAndChangesOnlyTheirOwnProducts() {
        long mine = seller.post("/products", text("Zqs brass lota", 0)).get("id").asLong();
        long shops = jdbc.sql("select id from product where slug = 'chai-mug-320-ml'").query(Long.class).single();
        long shopsVariant = jdbc.sql("select id from product_variant where product_id = :p order by id limit 1")
                .param("p", shops).query(Long.class).single();

        var list = seller.get("/products");
        assertThat(each(list.get("rows")).map(r -> r.get("id").asLong())).containsExactly(mine);
        assertThat(list.get("sellers")).isEmpty();
        assertThat(seller.get("/products/" + mine).get("text").get("name").asString()).isEqualTo("Zqs brass lota");
        assertThat(seller.get("/stock").get("rows")).isEmpty();

        // the shop's product is "not found" on every address, so its number tells nothing
        var gone = List.of(
                seller.send(GET, "/products/" + shops, null),
                seller.send(PUT, "/products/" + shops, text("Taken", 1)),
                seller.send(PUT, "/products/" + shops + "/variants", orange()),
                seller.send(PUT, "/products/" + shops + "/state", new StateText("stopped")),
                seller.send(PUT, "/products/" + shops + "/photos", Map.of("ids", List.of())),
                seller.send(PUT, "/prices/" + shopsVariant, new PriceText(BigDecimal.ONE)),
                seller.send(PUT, "/stock/" + shopsVariant, new StockText(0)));
        for (var answer : gone) {
            assertThat(answer).hasStatus(HttpStatus.NOT_FOUND);
        }
        assertThat(mvc.get().uri("/api/shop/products/chai-mug-320-ml")).hasStatusOk();

        // the departments are the shop's, with the seller's own products counted, and a seller adds none
        var departments = seller.get("/departments");
        assertThat(each(departments).mapToInt(d -> d.get("products").asInt()).sum()).isEqualTo(1);
        assertThat(seller.send(org.springframework.http.HttpMethod.POST, "/departments", Map.of("name", "Zqs pots")))
                .hasStatus(HttpStatus.METHOD_NOT_ALLOWED);

        // and the shop's own addresses stay closed to a seller
        for (var path : List.of("/products", "/products/" + mine, "/stock", "/departments")) {
            assertThat(seller.onAdmin().send(GET, path, null)).as(path).hasStatus(HttpStatus.FORBIDDEN);
        }
        // and the shop's staff, who are not sellers, have nothing under /api/seller
        assertThat(Admin.seller(mvc, json, jdbc, SignedIn.as(jdbc, app.shop.staff.Role.OWNER)).send(GET, "/products",
                null)).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void stoppingASellerTakesTheirProductsOffSaleAtOnceEvenInACart() {
        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("3")));
        var slug = onSale("Zqs steel tiffin");
        long variant = jdbc.sql("select v.id from product_variant v join product p on p.id = v.product_id"
                + " where p.slug = :slug").param("slug", slug).query(Long.class).single();

        var cart = new Cart();
        cart.set(variant, 1);
        assertThat(cart.line(slug).get("stand").asString()).isEqualTo("OK");

        owner.post("/sellers/" + application + "/stop", Map.of("reason", "Parcels went out late again and again."));

        assertThat(mvc.get().uri("/api/shop/products/" + slug)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(cart.line(slug).get("stand").asString()).isEqualTo("STOPPED");
        assertThat(cart.answer(variant, 2)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        // the shop's staff see why it is not on sale
        long id = jdbc.sql("select id from product where slug = :slug").param("slug", slug).query(Long.class).single();
        var form = owner.get("/products/" + id);
        assertThat(form.get("state").asString()).isEqualTo("live");
        assertThat(form.get("notOnSale").asString()).isEqualTo("Its seller is stopped, so it is not on sale.");
        // and the seller has no panel any more
        assertThat(seller.send(GET, "/products", null).getResponse().getStatus()).isIn(401, 404);
    }

    /** A product of the seller's, made and put on sale by the seller. */
    private String onSale(String name) {
        long id = seller.post("/products", taxed(text(name, 0))).get("id").asLong();
        long variant = seller.put("/products/" + id + "/variants", orange()).get("variants").get(0).get("id").asLong();
        seller.put("/prices/" + variant, new PriceText(new BigDecimal("1099")));
        seller.put("/stock/" + variant, new StockText(5));
        seller.upload("/products/" + id + "/photos", Admin.photo(Color.ORANGE), Map.of("colour", "orange"));
        var live = seller.put("/products/" + id + "/state", new StateText("live"));
        assertThat(live.hasNonNull("notOnSale")).isFalse();
        return live.get("slug").asString();
    }

    private String shownName() {
        return sellers.find(application).orElseThrow().shownName();
    }

    private ProductText text(String name, int version) {
        return new ProductText(version, department, name, "Hand-beaten, with a lid, for slow cooking.",
                List.of("Hand-beaten"), 2, 7,
                new LabelText("India", "Cooking pot", "1 piece", "maker", "Zqs Metal Works",
                        "2 Test Lane, Moradabad 244001", null, "", "Zqs Care", "2 Test Lane, Moradabad 244001",
                        "1800 123 4567", "care@test.invalid"),
                new TaxText("", null), List.of());
    }

    private static ProductText taxed(ProductText t) {
        return ProductAdminTests.taxed(t, "", "18");
    }

    private static Variants orange() {
        return new Variants(List.of(new VariantText(0, "ZQS-" + UUID.randomUUID().toString().substring(0, 8), "Orange",
                "#ff8800", "", new BigDecimal("1299"))));
    }

    /** An application of a firm in Karnataka, with a PAN and a GSTIN made up for it. */
    private static Sellers.Form form() {
        var random = ThreadLocalRandom.current();
        var pan = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            pan.append((char) ('A' + random.nextInt(26)));
        }
        pan.append('F').append((char) ('A' + random.nextInt(26))).append("%04d".formatted(random.nextInt(10_000)))
                .append((char) ('A' + random.nextInt(26)));
        var first14 = "29" + pan + "1Z";
        return new Sellers.Form("Zqs Metals " + random.nextInt(1000), "Zqs Metal Traders", "Ravi Kumar", pan.toString(),
                first14 + Checks.checkCharacter(first14), "Shop 9, 4th Cross, Jayanagar", "Bengaluru", "Karnataka",
                "560011", "Zqs Metal Traders", "123456789", "123456789", "ABCD0123456");
    }

    /** A guest's cart in a browser of its own. */
    private final class Cart {

        private @Nullable Cookie guest;

        void set(long variant, int quantity) {
            assertThat(answer(variant, quantity)).hasStatusOk();
        }

        org.springframework.test.web.servlet.assertj.MvcTestResult answer(long variant, int quantity) {
            var request = mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"quantity\":" + quantity + ",\"key\":\"" + UUID.randomUUID() + "\"}");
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

        JsonNode line(String slug) {
            var request = mvc.get().uri("/api/shop/cart");
            var answer = (guest == null ? request : request.cookie(guest)).exchange();
            assertThat(answer).hasStatusOk();
            return each(json.readTree(answer.getResponse().getContentAsByteArray()).get("lines"))
                    .filter(l -> l.get("slug").asString().equals(slug)).findFirst().orElseThrow();
        }
    }
}
