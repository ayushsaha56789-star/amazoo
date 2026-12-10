package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.math.BigDecimal;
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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the shop pays another seller: nothing until the days to send things back are over and the owner wrote the
 * rates, then a payout with its statement, paid once with the bank's number, and the seller sees their own only. The
 * rates here are made up for the test: the real ones are the owner's, as the accountant confirms them. Every test is
 * undone after it.
 */
@ShopTest
@Transactional
class PayoutTests {

    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Test Buyer", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Sellers sellers;

    Admin owner;
    Admin seller;
    long sellerRow;
    long department;
    long variant;

    @BeforeEach
    void aSellerWithAProductOnSale() {
        owner = Admin.owner(mvc, json, jdbc);
        department = owner.get("/departments").get(0).get("id").asLong();
        var phone = phone();
        long application = sellers.apply("+91" + phone, "paid" + phone + "@example.com", SellerPanelTests.form()).id();
        owner.post("/sellers/" + application + "/approve", Map.of());
        var approved = sellers.find(application).orElseThrow();
        sellerRow = approved.sellerId();
        seller = Admin.seller(mvc, json, jdbc, SignedIn.of(jdbc, approved.account()));
        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("5")));
        seller.put("/me/contact", SellerPanelTests.contact());

        var text = new ProductText(0, department, "Zqs brass bell", "Hand-cast, for the door.", List.of("Hand-cast"),
                2, 7,
                new LabelText("India", "Bell", "1 piece", "maker", "Zqs Metal Works", "2 Test Lane, Moradabad 244001",
                        null, "", "Zqs Care", "2 Test Lane, Moradabad 244001", "1800 123 4567", "care@test.invalid"),
                new TaxText("", null), List.of());
        long id = seller.post("/products", ProductAdminTests.taxed(text, "", "18")).get("id").asLong();
        variant = seller.put("/products/" + id + "/variants", new Variants(List.of(new VariantText(0,
                "ZQB-" + UUID.randomUUID().toString().substring(0, 8), "Gold", "#c9a227", "",
                new BigDecimal("499"))))).get("variants").get(0).get("id").asLong();
        seller.put("/prices/" + variant, new PriceText(new BigDecimal("399")));
        seller.put("/stock/" + variant, new StockText(9));
        seller.upload("/products/" + id + "/photos", Admin.photo(Color.YELLOW), Map.of("colour", "gold"));
        seller.put("/products/" + id + "/state", new StateText("live"));
    }

    @Test
    void aSellerIsPaidOnceTheReturnDaysAreOverWithTheRatesOfThatDay() {
        var buyer = new Browser();
        buyer.add(variant, 2);
        var number = buyer.buy(phone());
        deliver(number);
        var money = owner.with(Role.MONEY);

        // delivered today: the shopper may still send it back, so nothing is due
        assertThat(mine(money.get("/payouts").get("due"))).isNull();

        daysAgo(number, 30);
        var page = money.get("/payouts");
        var due = mine(page.get("due"));
        assertThat(due).isNotNull();
        assertThat(due.get("sales").decimalValue()).isEqualByComparingTo("798.00");
        assertThat(due.get("lines").get(0).get("quantity").asInt()).isEqualTo(2);
        // the commission of the Shop details page, until the department has its own
        assertThat(due.get("lines").get(0).get("percent").decimalValue()).isEqualByComparingTo("5");

        // no TCS and TDS rates yet: no payout
        assertThat(page.get("rates").hasNonNull("tcs")).isFalse();
        assertThat(money.refused(HttpMethod.POST, "/payouts/make", Map.of(), "rates"))
                .isEqualTo("Please write the TCS and TDS rates first, as the accountant confirms them.");

        // only the owner writes the rates
        assertThat(money.send(HttpMethod.PUT, "/payouts/rates", Map.of("tcs", 1, "tds", 0.1))).hasStatus(
                HttpStatus.FORBIDDEN);
        assertThat(owner.refused(HttpMethod.PUT, "/payouts/rates", Map.of("tcs", 100, "tds", 0.1), "tcs"))
                .isEqualTo("Please write a percent from 0 to 99.99, with at most 2 digits after the point.");
        var rates = owner.put("/payouts/rates", Map.of("tcs", 1, "tds", 0.1, "commissionGst", 18));
        assertThat(rates.get("tcs").decimalValue()).isEqualByComparingTo("1");
        owner.put("/payouts/rates/departments/" + department, Map.of("percent", 10));

        var made = money.post("/payouts/make", Map.of());
        var row = mine(made);
        assertThat(row).isNotNull();
        assertThat(row.get("status").asString()).isEqualTo("due");
        assertThat(row.get("number").asString()).matches("[A-Z0-9]+C/[0-9]{2}-[0-9]{2}/[0-9]{5}");
        // made once: the same things are never paid twice
        assertThat(mine(money.post("/payouts/make", Map.of()))).isNull();
        assertThat(mine(money.get("/payouts").get("due"))).isNull();

        long id = row.get("id").asLong();
        var statement = money.get("/payouts/" + id);
        // 2 at ₹399, ₹676.27 without the 18% GST; 10% of the department, 1% TCS and 0.1% TDS of the value
        // without GST
        assertThat(statement.get("taxable").decimalValue()).isEqualByComparingTo("676.27");
        assertThat(statement.get("commission").decimalValue()).isEqualByComparingTo("79.80");
        assertThat(statement.get("tcs").decimalValue()).isEqualByComparingTo("6.76");
        assertThat(statement.get("tds").decimalValue()).isEqualByComparingTo("0.68");
        // the GST on the commission only when the shop has a GSTIN
        var gst = statement.hasNonNull("gstRate") ? new BigDecimal("14.36") : BigDecimal.ZERO;
        assertThat(statement.get("commissionGst").decimalValue()).isEqualByComparingTo(gst);
        assertThat(statement.get("payout").get("amount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("710.76").subtract(gst));
        assertThat(statement.get("bankLast4").asString()).isEqualTo("6789");
        assertThat(statement.toString()).doesNotContain("Test Buyer", buyer.phone, "123456789");

        // the whole account number, to pay it, written in the log
        var bank = money.post("/payouts/" + id + "/bank", Map.of());
        assertThat(bank.get("account").asString()).isEqualTo("123456789");
        assertThat(jdbc.sql("select count(*) from audit_log where subject = 'payout' and subject_id = :id")
                .param("id", id).query(Long.class).single()).isEqualTo(2);

        assertThat(money.refused(HttpMethod.POST, "/payouts/" + id + "/paid", Map.of("reference", "12"), "reference"))
                .isEqualTo("Please write the bank's number for the payment (UTR): 6 to 35 letters and digits.");
        var paid = money.post("/payouts/" + id + "/paid", Map.of("reference", "utr0000test01"));
        assertThat(paid.get("status").asString()).isEqualTo("paid");
        assertThat(paid.get("reference").asString()).isEqualTo("UTR0000TEST01");
        assertThat(money.refused(HttpMethod.POST, "/payouts/" + id + "/paid", Map.of("reference", "UTR0000TEST02"),
                "reference")).isEqualTo("This payout was already paid.");
        // once paid, the account number is not shown again
        assertThat(money.refused(HttpMethod.POST, "/payouts/" + id + "/bank", Map.of(), "reference"))
                .isEqualTo("This payout was already paid.");

        // the seller sees their own payout and its statement, and nothing of who bought
        var theirs = seller.get("/payouts");
        assertThat(theirs).hasSize(1);
        assertThat(theirs.get(0).get("status").asString()).isEqualTo("paid");
        var own = seller.get("/payouts/" + id);
        assertThat(own.get("lines").get(0).get("order").asString()).isEqualTo(number);
        assertThat(own.toString()).doesNotContain("Test Buyer", buyer.phone);
    }

    @Test
    void anotherSellersPayoutIsNotFoundAndTheStaffPagesAreClosedToSellers() {
        var buyer = new Browser();
        buyer.add(variant, 1);
        var number = buyer.buy(phone());
        deliver(number);
        daysAgo(number, 30);
        owner.put("/payouts/rates", Map.of("tcs", 1, "tds", 0.1, "commissionGst", 18));
        long id = mine(owner.post("/payouts/make", Map.of())).get("id").asLong();

        var phone = phone();
        long application = sellers.apply("+91" + phone, "other" + phone + "@example.com", SellerPanelTests.form()).id();
        owner.post("/sellers/" + application + "/approve", Map.of());
        var other = Admin.seller(mvc, json, jdbc, SignedIn.of(jdbc, sellers.find(application).orElseThrow().account()));
        assertThat(other.get("/payouts")).isEmpty();
        assertThat(other.send(HttpMethod.GET, "/payouts/" + id, null)).hasStatus(HttpStatus.NOT_FOUND);
        // nor are the staff's pages a seller's
        assertThat(seller.onAdmin().send(HttpMethod.GET, "/payouts", null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(seller.onAdmin().send(HttpMethod.POST, "/payouts/" + id + "/bank", Map.of()))
                .hasStatus(HttpStatus.FORBIDDEN);
        // who packs does not see the payouts
        assertThat(owner.with(Role.PACKING).send(HttpMethod.GET, "/payouts", null)).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void anOpenReturnHoldsThePayoutBack() {
        var buyer = new Browser();
        buyer.add(variant, 1);
        var number = buyer.buy(phone());
        deliver(number);
        daysAgo(number, 30);
        assertThat(mine(owner.get("/payouts").get("due"))).isNotNull();
        jdbc.sql("""
                insert into return_request (order_id, status, reason, amount, refund_to, upi, sent_to)
                select id, 'asked', 'mind', 399, 'upi', 'test@okaxis', 'UPI ID te***@okaxis' from orders
                where number = :number
                """).param("number", Long.parseLong(number.replace("-", ""))).update();
        assertThat(mine(owner.get("/payouts").get("due"))).isNull();
    }

    // ----

    /** This seller's row of a list, or null. */
    private JsonNode mine(JsonNode rows) {
        return Admin.each(rows).filter(r -> r.get("seller").asLong() == sellerRow).findFirst().orElse(null);
    }

    /** As if the order was delivered that many days ago. */
    private void daysAgo(String number, int days) {
        jdbc.sql("""
                update order_status_history set at = at - make_interval(days => :days)
                where status = 'delivered' and order_id = (select id from orders where number = :number)
                """).param("days", days).param("number", Long.parseLong(number.replace("-", ""))).update();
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

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** A browser of its own, which buys and confirms with the code. */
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
            this.phone = phone;
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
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
            return number;
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }
}
