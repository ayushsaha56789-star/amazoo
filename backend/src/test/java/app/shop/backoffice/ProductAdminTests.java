package app.shop.backoffice;

import static app.shop.backoffice.Admin.each;
import static app.shop.backoffice.Admin.strings;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import java.awt.Color;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.DepartmentText;
import app.shop.backoffice.Forms.LabelText;
import app.shop.backoffice.Forms.ModelText;
import app.shop.backoffice.Forms.PhotoText;
import app.shop.backoffice.Forms.PriceText;
import app.shop.backoffice.Forms.ProductText;
import app.shop.backoffice.Forms.Sequence;
import app.shop.backoffice.Forms.StateText;
import app.shop.backoffice.Forms.StockText;
import app.shop.backoffice.Forms.TagText;
import app.shop.backoffice.Forms.TaxText;
import app.shop.backoffice.Forms.VariantText;
import app.shop.backoffice.Forms.Variants;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.Role;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Products, their sizes, prices, stock, photos and 3D models, as the admin website changes them. Every test is undone
 * after it.
 */
@ShopTest
@Transactional
class ProductAdminTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    ActivityLog log;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    Admin admin;
    long department;

    @BeforeEach
    void start() {
        admin = Admin.owner(mvc, json, jdbc);
        department = each(admin.post("/departments", new DepartmentText("Zq test department")))
                .filter(d -> d.get("name").asString().equals("Zq test department")).findFirst().orElseThrow()
                .get("id").asLong();
    }

    static final TaxText UNTAXED = new TaxText("", null);

    static LabelText label() {
        return new LabelText("India", "Umbrella", "1 piece", "maker", "Zq Works", "1 Test Road, Pune 411001", null, "",
                "Zq Care", "1 Test Road, Pune 411001", "1800 123 4567", "care@test.invalid");
    }

    ProductText text(String name, int version) {
        return new ProductText(version, department, name, "Opens with one hand and fits in any bag.",
                List.of("Opens with one hand"), 2, 7, label(), UNTAXED, List.of(new TagText("use", "rain")));
    }

    /** The same words with this HSN code and GST rate. */
    static ProductText taxed(ProductText t, String hsn, String rate) {
        return new ProductText(t.version(), t.department(), t.name(), t.summary(), t.facts(), t.dispatchDays(),
                t.returnDays(), t.label(), new TaxText(hsn, new BigDecimal(rate)), t.tags());
    }

    Variants yellow(long id, String sku, String mrp) {
        return new Variants(List.of(new VariantText(id, sku, "Yellow", "#ffcc00", "", new BigDecimal(mrp))));
    }

    /** A product with everything but a photo: one yellow kind of MRP ₹999, at ₹899, with 20 left. */
    JsonNode made(String name, String sku) {
        long id = admin.post("/products", text(name, 0)).get("id").asLong();
        long variant = admin.put("/products/" + id + "/variants", yellow(0, sku, "999")).get("variants").get(0).get("id")
                .asLong();
        admin.put("/prices/" + variant, new PriceText(new BigDecimal("899")));
        admin.put("/stock/" + variant, new StockText(20));
        return admin.get("/products/" + id);
    }

    static long variant(JsonNode form) {
        return form.get("variants").get(0).get("id").asLong();
    }

    static BigDecimal money(JsonNode amount) {
        return new BigDecimal(amount.asString());
    }

    List<String> sentences(long product) {
        return log.read(null, "product", product, null).stream().map(e -> e.sentence()).toList();
    }

    @Test
    void aProductGoesOnSaleOnlyWhenItHasEverythingItNeeds() {
        var draft = admin.post("/products", new ProductText(0, department, "Zqx folding umbrella", "", List.of(), 2, 7,
                new LabelText("", "", "", "maker", "", "", null, "", "", "", "", ""), UNTAXED, List.of()));
        long id = draft.get("id").asLong();
        assertThat(draft.get("state").asString()).isEqualTo("draft");
        assertThat(strings(draft.get("missing"))).contains("a description", "at least one size or colour", "a photo",
                "the country of origin", "the name and address of the maker");
        assertThat(admin.refused(PUT, "/products/" + id + "/state", new StateText("live"), "state"))
                .startsWith("Before it can go on sale, it needs a description, at least one size or colour, ");

        admin.put("/products/" + id, text("Zqx folding umbrella", draft.get("text").get("version").asInt()));
        long variant = variant(admin.put("/products/" + id + "/variants", yellow(0, "ZQX-UMB-Y", "999")));
        assertThat(admin.refused(PUT, "/prices/" + variant, new PriceText(new BigDecimal("1200")), "price"))
                .isEqualTo("The price can be at most the MRP of ₹999. The law does not allow more.");
        var priced = admin.put("/prices/" + variant, new PriceText(new BigDecimal("899")));
        assertThat(money(priced.get("price"))).isEqualByComparingTo("899");
        assertThat(admin.put("/stock/" + variant, new StockText(20)).get("left").asInt()).isEqualTo(20);

        var photographed = admin.upload("/products/" + id + "/photos", Admin.photo(Color.YELLOW), Map.of("colour", "yellow"));
        assertThat(photographed.get("photos")).singleElement().satisfies(p -> {
            assertThat(p.get("colour").asString()).isEqualTo("Yellow");
            assertThat(p.get("alt").asString()).isEqualTo("Zqx folding umbrella, Yellow");
            assertThat(p.get("image").get("widths")).isNotEmpty();
        });
        assertThat(photographed.get("missing")).isEmpty();

        var live = admin.put("/products/" + id + "/state", new StateText("live"));
        assertThat(live.get("state").asString()).isEqualTo("live");
        assertThat(mvc.get().uri("/api/shop/products/" + live.get("slug").asString())).hasStatusOk();
        long photo = live.get("photos").get(0).get("id").asLong();
        assertThat(admin.refused(DELETE, "/products/" + id + "/photos/" + photo, null, "photo"))
                .startsWith("A product on sale needs at least one photo.");

        assertThat(sentences(id)).contains("Added the product “Zqx folding umbrella”.",
                "Changed the price of “Zqx folding umbrella, Yellow”.", "Changed the stock of “Zqx folding umbrella, Yellow”.",
                "Added a photo to “Zqx folding umbrella”.", "Put “Zqx folding umbrella” on sale.");
        assertThat(log.read(null, "product", id, null)).filteredOn(e -> e.sentence().startsWith("Changed the price"))
                .singleElement().satisfies(e -> assertThat(e.changes()).containsExactly(
                        new ActivityLog.Change("Price", "none", "₹899")));
    }

    @Test
    void aChangeNeverOverwritesWhatSomebodyElseChangedMeanwhile() {
        var form = admin.post("/products", text("Zqx cloth bag", 0));
        long id = form.get("id").asLong();
        int version = form.get("text").get("version").asInt();
        var changed = admin.put("/products/" + id, text("Zqx cloth bag, large", version));
        assertThat(changed.get("text").get("name").asString()).isEqualTo("Zqx cloth bag, large");
        assertThat(admin.refused(PUT, "/products/" + id, text("Zqx cloth bag, small", version), "version"))
                .startsWith("Someone else changed this product in the meantime.");
        assertThat(log.read(null, "product", id, null)).filteredOn(e -> e.sentence().startsWith("Changed the product"))
                .singleElement().satisfies(e -> assertThat(e.changes())
                        .containsExactly(new ActivityLog.Change("Name", "Zqx cloth bag", "Zqx cloth bag, large")));
    }

    @Test
    void wrongInputIsMarkedFieldByField() {
        var bad = new ProductText(0, department, " ", "", List.of(""), 0, 99, new LabelText("", "", "", "seller", "", "",
                null, "", "", "", "call me", "not an address"), new TaxText("69 12", null), List.of(new TagText("use", "")));
        var answer = admin.send(POST, "/products", bad);
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var fields = admin.read(answer).get("fields");
        assertThat(fields.get("name").asString()).isEqualTo("Please give the product a name.");
        assertThat(fields.get("dispatchDays").asString()).isEqualTo("Dispatch takes 1 to 30 days.");
        assertThat(fields.get("returnDays").asString()).isEqualTo("Returns are open for 0 to 60 days.");
        assertThat(fields.get("label.makerRole").asString()).isEqualTo("Choose maker, packer or importer.");
        assertThat(fields.get("label.careEmail").asString()).isEqualTo("This email address does not look right.");
        assertThat(fields.get("label.carePhone")).isNotNull();
        assertThat(fields.get("facts[0]")).isNotNull();
        assertThat(fields.get("tags[0].value")).isNotNull();
        assertThat(fields.get("tax.hsn").asString()).isEqualTo("An HSN code has 4, 6 or 8 digits.");
        assertThat(admin.refused(POST, "/products", new ProductText(0, 999_999, "Zqx lost", "", List.of(), 2, 7, label(),
                UNTAXED, List.of()), "department")).isEqualTo("Please choose a department.");
        assertThat(admin.send(GET, "/products/999999", null)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void theTaxOfAProductIsWhatItsInvoicesWillSay() {
        var form = made("Zqx clay cup", "ZQX-CUP-Y");
        long id = form.get("id").asLong();
        assertThat(form.get("text").get("tax").get("hsn").asString()).isEmpty();
        var none = form.get("text").get("tax").path("gstRate");
        assertThat(none.isMissingNode() || none.isNull()).isTrue();

        var taxed = admin.put("/products/" + id, taxed(text("Zqx clay cup", form.get("text").get("version").asInt()),
                "691200", "5"));
        assertThat(taxed.get("text").get("tax").get("hsn").asString()).isEqualTo("691200");
        assertThat(money(taxed.get("text").get("tax").get("gstRate"))).isEqualByComparingTo("5");
        assertThat(log.read(null, "product", id, null)).filteredOn(e -> e.sentence().startsWith("Changed the product"))
                .singleElement().satisfies(e -> assertThat(e.changes()).containsExactly(
                        new ActivityLog.Change("HSN code", "", "691200"), new ActivityLog.Change("GST rate", "", "5%")));

        var now = text("Zqx clay cup", taxed.get("text").get("version").asInt());
        assertThat(admin.refused(PUT, "/products/" + id, taxed(now, "6912", "12"), "tax.gstRate"))
                .isEqualTo("Please choose one of the GST rates of the list.");
        assertThat(admin.refused(PUT, "/products/" + id, taxed(now, "69120", "5"), "tax.hsn"))
                .isEqualTo("An HSN code has 4, 6 or 8 digits.");
        var quarter = admin.put("/products/" + id, taxed(now, "7102", "0.25"));
        assertThat(money(quarter.get("text").get("tax").get("gstRate"))).isEqualByComparingTo("0.25");
    }

    @Test
    void withAGstinAProductNeedsItsGstRateBeforeItGoesOnSale() {
        settings.change(Map.of("seller.gstin", "29ABCDE1234F1ZW"));
        var form = made("Zqx clay pot", "ZQX-POT-Y");
        long id = form.get("id").asLong();
        assertThat(strings(form.get("missing"))).containsExactly("a photo", "the GST rate");
        admin.upload("/products/" + id + "/photos", Admin.photo(Color.YELLOW), Map.of("colour", "yellow"));
        assertThat(admin.refused(PUT, "/products/" + id + "/state", new StateText("live"), "state"))
                .isEqualTo("Before it can go on sale, it needs the GST rate.");

        int version = admin.get("/products/" + id).get("text").get("version").asInt();
        assertThat(admin.put("/products/" + id, taxed(text("Zqx clay pot", version), "", "18")).get("missing")).isEmpty();
        assertThat(admin.put("/products/" + id + "/state", new StateText("live")).get("state").asString())
                .isEqualTo("live");
    }

    @Test
    void theMrpCannotFallBelowThePrice() {
        var form = made("Zqx steel bottle", "ZQX-BOT-Y");
        long id = form.get("id").asLong();
        assertThat(admin.refused(PUT, "/products/" + id + "/variants", yellow(variant(form), "ZQX-BOT-Y", "800"),
                "variants[0].mrp")).isEqualTo("The MRP cannot be below the price of ₹899. Please lower the price first.");
        var raised = admin.put("/products/" + id + "/variants", yellow(variant(form), "ZQX-BOT-Y", "1099"));
        assertThat(money(raised.get("variants").get(0).get("mrp"))).isEqualByComparingTo("1099");
    }

    @Test
    void aSizeKeepsItsPriceAndStockWhenItIsRenamedOrComesBack() {
        long id = admin.post("/products", text("Zqx cotton shirt", 0)).get("id").asLong();
        var two = admin.put("/products/" + id + "/variants", new Variants(List.of(
                new VariantText(0, "ZQX-SH-S", "White", "#ffffff", "S", new BigDecimal("999")),
                new VariantText(0, "ZQX-SH-M", "White", "#ffffff", "M", new BigDecimal("999")))));
        long small = two.get("variants").get(0).get("id").asLong();
        long medium = two.get("variants").get(1).get("id").asLong();
        admin.put("/prices/" + small, new PriceText(new BigDecimal("500")));
        admin.put("/prices/" + medium, new PriceText(new BigDecimal("550")));
        admin.put("/stock/" + small, new StockText(3));
        admin.put("/stock/" + medium, new StockText(4));

        // a new name for one, and the two SKUs swapped
        var renamed = admin.put("/products/" + id + "/variants", new Variants(List.of(
                new VariantText(small, "ZQX-SH-M", "White", "#ffffff", "Small", new BigDecimal("999")),
                new VariantText(medium, "ZQX-SH-S", "White", "#ffffff", "M", new BigDecimal("999")))));
        assertThat(renamed.get("variants")).satisfiesExactly(v -> {
            assertThat(v.get("id").asLong()).isEqualTo(small);
            assertThat(v.get("size").asString()).isEqualTo("Small");
            assertThat(v.get("sku").asString()).isEqualTo("ZQX-SH-M");
            assertThat(money(v.get("price"))).isEqualByComparingTo("500");
            assertThat(v.get("left").asInt()).isEqualTo(3);
        }, v -> {
            assertThat(v.get("sku").asString()).isEqualTo("ZQX-SH-S");
            assertThat(money(v.get("price"))).isEqualByComparingTo("550");
        });

        // M is no longer offered, and then it is again, with what it had
        var one = admin.put("/products/" + id + "/variants", new Variants(List.of(
                new VariantText(small, "ZQX-SH-M", "White", "#ffffff", "Small", new BigDecimal("999")))));
        assertThat(one.get("variants")).hasSize(1);
        assertThat(admin.send(PUT, "/stock/" + medium, new StockText(9))).hasStatus(HttpStatus.NOT_FOUND);
        var back = admin.put("/products/" + id + "/variants", new Variants(List.of(
                new VariantText(small, "ZQX-SH-M", "White", "#ffffff", "Small", new BigDecimal("999")),
                new VariantText(0, "ZQX-SH-M2", "white", "#ffffff", "m", new BigDecimal("999")))));
        assertThat(back.get("variants").get(1).get("id").asLong()).isEqualTo(medium);
        assertThat(back.get("variants").get(1).get("left").asInt()).isEqualTo(4);

        assertThat(admin.refused(PUT, "/products/" + id + "/variants", new Variants(List.of(
                new VariantText(small, "ZQX-SH-X", "White", "#ffffff", "Small", null),
                new VariantText(0, "zqx-sh-x", "White", "#ffffff", "L", null))), "variants[1].sku"))
                .isEqualTo("This SKU is in the list twice. Every size needs its own.");
        var other = made("Zqx other shirt", "ZQX-OTHER");
        assertThat(admin.refused(PUT, "/products/" + id + "/variants", new Variants(List.of(
                new VariantText(small, "zqx-other", "White", "#ffffff", "Small", null))), "variants[0].sku"))
                .isEqualTo("This SKU is already used by “Zqx other shirt”.");
        assertThat(other.get("variants")).hasSize(1);
    }

    @Test
    void photosCanBeOrderedDescribedAndRemoved() {
        var form = made("Zqx table lamp", "ZQX-LAMP-Y");
        long id = form.get("id").asLong();
        admin.upload("/products/" + id + "/photos", Admin.photo(Color.YELLOW), Map.of("alt", "From the front"));
        var two = admin.upload("/products/" + id + "/photos", Admin.photo(Color.BLUE), Map.of("alt", "From the side"));
        var ids = each(two.get("photos")).map(p -> p.get("id").asLong()).toList();
        assertThat(ids).hasSize(2);

        var turned = admin.put("/products/" + id + "/photos", new Sequence(ids.reversed()));
        assertThat(each(turned.get("photos")).map(p -> p.get("alt").asString())).containsExactly("From the side",
                "From the front");
        assertThat(admin.refused(PUT, "/products/" + id + "/photos", new Sequence(List.of(ids.getFirst())), "order"))
                .isEqualTo("The photos changed in the meantime. Please open the product again.");

        var described = admin.put("/products/" + id + "/photos/" + ids.getFirst(), new PhotoText("YELLOW", "Lit up at night"));
        assertThat(described.get("photos").get(1).get("alt").asString()).isEqualTo("Lit up at night");
        assertThat(described.get("photos").get(1).get("colour").asString()).isEqualTo("Yellow");
        assertThat(admin.refused(PUT, "/products/" + id + "/photos/" + ids.getFirst(), new PhotoText("Purple", "Lit"),
                "colour")).isEqualTo("Please choose one of the colours of this product, or none.");

        var left = admin.delete("/products/" + id + "/photos/" + ids.getLast());
        assertThat(left.get("photos")).hasSize(1);
        assertThat(admin.send(DELETE, "/products/" + id + "/photos/" + ids.getLast(), null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(sentences(id)).contains("Changed the order of the photos of “Zqx table lamp”.",
                "Changed a photo of “Zqx table lamp”.", "Removed a photo from “Zqx table lamp”.");
    }

    @Test
    void aProductMayHaveOne3dModelThatSaysWhatItShowsAndInWhichColours() throws Exception {
        var form = made("Zqx steel bottle", "ZQX-BOT-Y");
        long id = form.get("id").asLong();
        var path = "/products/" + id + "/model";
        assertThat(form.has("model")).isFalse();
        var bottle = new ClassPathResource("sample/models/bottle.glb").getContentAsByteArray();

        // what is not a model, or says too much, is refused before anything is kept
        long kept = models();
        assertThat(admin.refusedFile(path, "not a model".getBytes(StandardCharsets.UTF_8), Map.of(), "file"))
                .isEqualTo("Please choose a 3D model in the glTF binary format: a .glb file.");
        assertThat(admin.refusedFile(path, new byte[0], Map.of(), "file")).isEqualTo("Please choose a 3D model: a .glb file.");
        assertThat(admin.refusedFile(path, bottle, Map.of("alt", "x".repeat(201)), "alt")).isEqualTo("At most 200 letters.");
        assertThat(models()).isEqualTo(kept);
        // nor may somebody who only looks, or only sets prices, add one
        assertThat(admin.with().sendFile(path, bottle, Map.of())).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(admin.with(Role.PRICES).sendFile(path, bottle, Map.of())).hasStatus(HttpStatus.FORBIDDEN);

        // without words of its own, it is the model of the product
        var added = admin.with(Role.PRODUCTS).upload(path, bottle, Map.of()).get("model");
        assertThat(added.get("alt").asString()).isEqualTo("3D model of Zqx steel bottle");
        assertThat(added.get("bytes").asLong()).isEqualTo(bottle.length);
        assertThat(strings(added.get("variants"))).containsExactly("Teal", "Orange", "Black");
        assertThat(mvc.get().uri("/media/" + added.get("media").asString() + "/model.glb")).hasStatusOk()
                .hasContentType("model/gltf-binary");

        var described = admin.put(path, new ModelText("  The bottle from every side "));
        assertThat(described.get("model").get("alt").asString()).isEqualTo("The bottle from every side");
        // a model is never needed to go on sale
        assertThat(strings(described.get("missing"))).containsExactly("a photo");
        assertThat(admin.refused(PUT, path, new ModelText(" "), "alt")).isEqualTo("Please say what the 3D model shows.");

        // a new one takes the place of the old
        var again = admin.upload(path, bottle, Map.of("alt", "Turns in teal")).get("model");
        assertThat(again.get("media").asString()).isNotEqualTo(added.get("media").asString());
        assertThat(again.get("alt").asString()).isEqualTo("Turns in teal");

        // the shop shows it in those colours of the product that the model has
        long yellow = variant(form);
        var variants = admin.put("/products/" + id + "/variants", new Variants(List.of(
                new VariantText(yellow, "ZQX-BOT-Y", "Yellow", "#ffcc00", "", new BigDecimal("999")),
                new VariantText(0, "ZQX-BOT-T", "Teal", "#008080", "", new BigDecimal("999")))));
        long teal = each(variants.get("variants")).filter(v -> v.get("colour").asString().equals("Teal")).findFirst()
                .orElseThrow().get("id").asLong();
        admin.put("/prices/" + teal, new PriceText(new BigDecimal("899")));
        admin.put("/stock/" + teal, new StockText(5));
        admin.upload("/products/" + id + "/photos", Admin.photo(Color.YELLOW), Map.of("colour", "yellow"));
        var slug = admin.put("/products/" + id + "/state", new StateText("live")).get("slug").asString();
        var shown = shop(slug).get("model");
        assertThat(shown.get("id").asString()).isEqualTo(again.get("media").asString());
        assertThat(shown.get("alt").asString()).isEqualTo("Turns in teal");
        assertThat(shown.get("bytes").asLong()).isEqualTo(bottle.length);
        assertThat(strings(shown.get("colours"))).containsExactly("Teal");

        var removed = admin.delete(path);
        assertThat(removed.has("model")).isFalse();
        assertThat(shop(slug).has("model")).isFalse();
        assertThat(admin.send(DELETE, path, null)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(admin.send(PUT, path, new ModelText("Gone"))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(sentences(id)).contains("Added a 3D model to “Zqx steel bottle”.",
                "Changed the 3D model of “Zqx steel bottle”.", "Removed the 3D model from “Zqx steel bottle”.");
        assertThat(log.read(null, "product", id, null)).filteredOn(e -> !e.changes().isEmpty())
                .filteredOn(e -> e.sentence().startsWith("Changed the 3D model")).singleElement()
                .satisfies(e -> assertThat(e.changes()).containsExactly(new ActivityLog.Change("What it shows",
                        "3D model of Zqx steel bottle", "The bottle from every side")));
    }

    private long models() {
        return jdbc.sql("select count(*) from media where kind = 'model'").query(Long.class).single();
    }

    private JsonNode shop(String slug) {
        var answer = mvc.get().uri("/api/shop/products/" + slug).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    @Test
    void eachRoleMayDoItsOwnWorkOnly() {
        var form = made("Zqx pen stand", "ZQX-PEN-Y");
        long id = form.get("id").asLong();
        long variant = variant(form);

        assertThat(admin.nobody().send(GET, "/products", null)).hasStatus(HttpStatus.UNAUTHORIZED);
        var reader = admin.with();
        assertThat(reader.send(GET, "/products/" + id, null)).hasStatusOk();
        assertThat(reader.send(POST, "/products", text("Zqx not allowed", 0))).hasStatus(HttpStatus.FORBIDDEN);

        var pricer = admin.with(Role.PRICES);
        assertThat(pricer.send(PUT, "/prices/" + variant, new PriceText(new BigDecimal("849")))).hasStatusOk();
        assertThat(pricer.send(PUT, "/products/" + id + "/state", new StateText("stopped"))).hasStatusOk();
        assertThat(pricer.send(PUT, "/stock/" + variant, new StockText(5))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(pricer.send(PUT, "/products/" + id, text("Zqx pen stand", 0))).hasStatus(HttpStatus.FORBIDDEN);

        var keeper = admin.with(Role.PRODUCTS);
        assertThat(keeper.send(PUT, "/stock/" + variant, new StockText(5))).hasStatusOk();
        assertThat(keeper.send(PUT, "/prices/" + variant, new PriceText(new BigDecimal("800")))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(keeper.send(PUT, "/products/" + id + "/state", new StateText("draft"))).hasStatus(HttpStatus.FORBIDDEN);

        // a change without the token of the admin website is refused, whoever sends it
        assertThat(keeper.sendWithoutToken(POST, "/departments", new DepartmentText("Zq sneaky")))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(sentences(id)).as("the log names who did what").isNotEmpty();
        assertThat(log.read(keeper.account(), "product", id, null)).extracting(e -> e.sentence()).singleElement()
                .asString().startsWith("Changed the stock of");
    }

    @Test
    void theListsFindProductsBySkuStateAndStock() {
        var form = made("Zqx garden hose", "ZQH-15M");
        long id = form.get("id").asLong();
        admin.put("/stock/" + variant(form), new StockText(0));

        assertThat(admin.get("/products?q=zqx-garden").get("rows")).singleElement()
                .satisfies(r -> {
                    assertThat(r.get("id").asLong()).isEqualTo(id);
                    assertThat(r.get("department").asString()).isEqualTo("Zq test department");
                    assertThat(money(r.get("priceFrom"))).isEqualByComparingTo("899");
                    assertThat(r.get("fewLeft").asBoolean()).isTrue();
                    assertThat(strings(r.get("missing"))).containsExactly("a photo");
                });
        assertThat(admin.get("/products?q=zqh-15").get("total").asInt()).isEqualTo(1);
        assertThat(admin.get("/products?q=zqx-garden&state=live").get("total").asInt()).isZero();
        assertThat(admin.get("/products?q=zqx-garden&state=draft&few=true&department=" + department).get("total").asInt())
                .isEqualTo(1);
        assertThat(admin.get("/products").get("total").asInt()).isGreaterThanOrEqualTo(13);
        assertThat(admin.refused(GET, "/products?state=sold", null, "state")).isEqualTo("Choose draft, on sale or off sale.");

        assertThat(admin.get("/stock?q=zqh-15&few=true").get("rows")).singleElement().satisfies(r -> {
            assertThat(r.get("left").asInt()).isZero();
            assertThat(r.get("few").asBoolean()).isTrue();
            assertThat(r.get("name").asString()).isEqualTo("Zqx garden hose");
        });
        assertThat(admin.get("/stock").get("total").asInt()).isGreaterThan(12);
    }

    @Test
    void aNewProductStartsWithTheMakerOfTheLastOne() {
        made("Zqx desk fan", "ZQX-FAN-Y");
        var fresh = admin.get("/products/new");
        assertThat(fresh.get("department").asLong()).isEqualTo(department);
        assertThat(fresh.get("name").asString()).isEmpty();
        assertThat(fresh.get("label").get("makerName").asString()).isEqualTo("Zq Works");
        assertThat(fresh.get("label").get("countryOfOrigin").asString()).isEmpty();
    }
}
