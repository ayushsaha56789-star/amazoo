package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.CreditNotes;
import app.shop.orders.Invoices;
import app.shop.orders.Invoices.Split;
import app.shop.orders.Orders;
import app.shop.orders.Returns;
import app.shop.platform.Rupees;
import app.shop.settings.Settings;
import app.shop.staff.Role;
import app.shop.stock.Stock;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Credit notes. When the money of a return is sent, the return gets a credit note: the next number of the financial
 * year in a series of its own, which lowers the invoice of its order by what came back, taxed as the invoice taxed it.
 * Who packs, who keeps the money and the shopper download it.
 */
@ShopTest
class CreditNoteTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Pattern NUMBER = Pattern.compile("CN/(\\d{2}-\\d{2})/(\\d{6})");
    private static final String KARNATAKA = "29ABCDE1234F1Z5";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    @Autowired
    Orders orders;

    @Autowired
    Returns returns;

    @Autowired
    CreditNotes creditNotes;

    @Autowired
    Settings settings;

    @Test
    void sendingTheMoneyOfAReturnMakesTheNextCreditNoteWhichLowersTheInvoice() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            var number = shopper.buy(mug, 2, phone, "Karnataka");
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            var money = owner.with(Role.MONEY);
            var invoice = deliver(packer, number);
            shopper.signIn(phone);
            backWithUs(shopper, packer, number, false);
            var path = "/returns/" + number;

            // until the money is sent there is none
            assertThat(none(packer.get(path).path("creditNote"))).isTrue();
            assertThat(packer.send(HttpMethod.GET, path + "/credit-note", null)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(none(shopper.read(shopper.page(number)).get("returning").path("creditNote"))).isTrue();
            assertThat(shopper.creditNote(number)).hasStatus(HttpStatus.NOT_FOUND);

            // sent: the next number of this financial year, which who packs, who keeps the money and the shopper see
            var utr = utr();
            money.post(path + "/refunded", Map.of("reference", utr));
            var note = packer.get(path).get("creditNote").asString();
            var m = NUMBER.matcher(note);
            assertThat(m.matches()).as(note).isTrue();
            assertThat(m.group(1)).isEqualTo(Invoices.year(Instant.now()));
            assertThat(money.get(path).get("creditNote").asString()).isEqualTo(note);
            assertThat(shopper.read(shopper.page(number)).get("returning").get("creditNote").asString())
                    .isEqualTo(note);

            // it lowers the invoice by what went back: one mug of the two, and not the delivery
            var back = returned(number);
            var paper = creditNotes.note(back, order(number)).orElseThrow();
            assertThat(paper.invoice().number()).isEqualTo(invoice);
            assertThat(paper.split()).isEqualTo(Split.NONE);
            assertThat(paper.rows()).singleElement().satisfies(row -> {
                assertThat(row.quantity()).isOne();
                assertThat(row.rate()).isNull();
            });
            assertThat(paper.totals().amount()).isEqualByComparingTo(back.back());

            var answer = shopper.creditNote(number);
            assertThat(answer).hasStatusOk();
            var response = answer.getResponse();
            assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PDF_VALUE);
            assertThat(response.getHeader(HttpHeaders.CONTENT_DISPOSITION))
                    .isEqualTo("attachment; filename=\"credit-note-" + note.replace('/', '-') + ".pdf\"");
            assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
            var text = text(response.getContentAsByteArray());
            assertThat(text).contains(settings.shopName(), "Credit note", note, invoice, number, "Issued to",
                    "Asha Rao", "Karnataka 560001", "Goods returned", "Rupees ", " Only",
                    "This credit note lowers invoice " + invoice + " by the things that came back.",
                    "This credit note is made by computer and needs no signature.");
            assertThat(text).doesNotContain("GST", "Cash on delivery", "Billed and delivered to");
            var sum = Rupees.of(back.back());
            assertThat(text).contains(sum.contains(".") ? sum : sum + ".00");
            assertThat(text(file(money.send(HttpMethod.GET, path + "/credit-note", null)))).contains(note);

            // only who packs, who keeps the money and the shopper get it
            assertThat(owner.send(HttpMethod.GET, path + "/credit-note", null)).hasStatusOk();
            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.GET, path + "/credit-note", null))
                    .hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.nobody().send(HttpMethod.GET, path + "/credit-note", null))
                    .hasStatus(HttpStatus.UNAUTHORIZED);
            assertThat(new Browser().creditNote(number)).hasStatus(HttpStatus.NOT_FOUND);

            // the same press again makes no other, and the next return's takes the next number
            money.post(path + "/refunded", Map.of("reference", utr));
            assertThat(jdbc.sql("select count(*) from credit_note where order_id = :id")
                    .param("id", order(number).id()).query(Integer.class).single()).isOne();
            var other = shopper.buy(mug, 1, phone, "Karnataka");
            deliver(packer, other);
            backWithUs(shopper, packer, other, false);
            money.post("/returns/" + other + "/refunded", Map.of("reference", utr()));
            assertThat(serial(packer.get("/returns/" + other).get("creditNote").asString())).isEqualTo(serial(note) + 1);
        });
    }

    @Test
    void withAGstinItSplitsTheTaxAsTheInvoiceDidAndTheDeliveryGoesBackAtTheHighestRate() {
        long mug = mug();
        keeping(mug, () -> selling(Map.of("seller.legal-name", "Asha Traders Private Limited",
                "seller.address", "No. 5, MG Road\nBengaluru, Karnataka 560001", "seller.gstin", KARNATAKA), () -> taxed(
                mug, "6912", new BigDecimal("5"), () -> {
                    var phone = phone();
                    var shopper = new Browser();
                    var number = shopper.buy(mug, 1, phone, "Maharashtra");
                    var owner = Admin.owner(mvc, json, jdbc);
                    var packer = owner.with(Role.PACKING);
                    deliver(packer, number);
                    shopper.signIn(phone);
                    backWithUs(shopper, packer, number, true);
                    owner.with(Role.MONEY).post("/returns/" + number + "/refunded", Map.of("reference", utr()));

                    var back = returned(number);
                    assertThat(back.delivery()).isPositive();
                    var paper = creditNotes.note(back, order(number)).orElseThrow();
                    assertThat(paper.split()).isEqualTo(Split.INTEGRATED);
                    assertThat(paper.placeOfSupply()).isEqualTo("Maharashtra (27)");
                    assertThat(paper.note().seller().gstin()).isEqualTo(KARNATAKA);
                    assertThat(paper.rows()).hasSize(2);
                    var delivery = paper.rows().getLast();
                    assertThat(delivery.name()).isEqualTo("Delivery");
                    assertThat(delivery.amount()).isEqualByComparingTo(back.delivery());
                    assertThat(delivery.rate()).isEqualByComparingTo("5");
                    for (var row : paper.rows()) {
                        assertThat(row.integrated()).isPositive();
                        assertThat(row.central()).isZero();
                        assertThat(row.taxable().add(row.integrated())).isEqualByComparingTo(row.amount());
                    }
                    assertThat(paper.totals().amount()).isEqualByComparingTo(back.back());
                    var text = text(shopper.file(shopper.creditNote(number)));
                    assertThat(text).contains("Credit note", "Asha Traders Private Limited", "GSTIN " + KARNATAKA,
                            "Maharashtra (27)", "6912", "5%", "IGST", "Delivery", "The prices include GST.",
                            "by the things that came back and the delivery charge given back with them.")
                            .doesNotContain("CGST", "SGST", "Tax invoice");

                    // the seller's details change later: the credit note keeps those of its day
                    settings.change(Map.of("seller.legal-name", "Second Name Traders"));
                    assertThat(text(shopper.file(shopper.creditNote(number)))).contains("Asha Traders Private Limited")
                            .doesNotContain("Second Name Traders");
                })));
    }

    @Test
    void whatWasSoldWithoutTaxComesBackWithoutItAndAnOrderWithoutAnInvoiceGetsNone() {
        long mug = mug();
        keeping(mug, () -> selling(Map.of("seller.gstin", ""), () -> taxed(mug, "6912", new BigDecimal("5"), () -> {
            var phone = phone();
            var shopper = new Browser();
            var sold = shopper.buy(mug, 1, phone, "Karnataka");
            var old = shopper.buy(mug, 1, phone, "Karnataka");
            var owner = Admin.owner(mvc, json, jdbc);
            var packer = owner.with(Role.PACKING);
            var money = owner.with(Role.MONEY);
            deliver(packer, sold);
            deliver(packer, old);
            shopper.signIn(phone);

            // the seller has a GSTIN only since the parcel left: its invoice had no tax, so its credit note has none
            settings.change(Map.of("seller.gstin", KARNATAKA));
            backWithUs(shopper, packer, sold, false);
            money.post("/returns/" + sold + "/refunded", Map.of("reference", utr()));
            var paper = creditNotes.note(returned(sold), order(sold)).orElseThrow();
            assertThat(paper.split()).isEqualTo(Split.NONE);
            assertThat(paper.rows()).allSatisfy(row -> assertThat(row.rate()).isNull());
            assertThat(text(shopper.file(shopper.creditNote(sold)))).contains("Credit note")
                    .doesNotContain("CGST", "SGST", "IGST", "The prices include GST.");

            // an order delivered before the shop made invoices has none to lower
            jdbc.sql("delete from invoice where order_id = :id").param("id", order(old).id()).update();
            backWithUs(shopper, packer, old, false);
            money.post("/returns/" + old + "/refunded", Map.of("reference", utr()));
            assertThat(none(packer.get("/returns/" + old).path("creditNote"))).isTrue();
            assertThat(shopper.creditNote(old)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(creditNotes.of(returned(old).id())).isEmpty();
        })));
    }

    /** Packed, handed to the courier, out and delivered; the number of its invoice. */
    private static String deliver(Admin packer, String number) {
        var path = "/orders/" + number;
        var invoice = packer.post(path + "/packed", Map.of()).get("invoice").asString();
        packer.post(path + "/shipped", Map.of("courier", "Delhivery", "tracking",
                "DL" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/out", Map.of());
        packer.post(path + "/delivered", Map.of());
        return invoice;
    }

    /**
     * The shopper sends the first thing back, one of it, a courier collects it and the shop takes it back: with the
     * delivery charge too when "deliveryBack".
     */
    private static void backWithUs(Browser shopper, Admin packer, String number, boolean deliveryBack) {
        var ask = new LinkedHashMap<String, Object>();
        ask.put("things", List.of(Map.of("position", 0, "quantity", 1)));
        ask.put("reason", deliveryBack ? "WRONG" : "DAMAGED");
        ask.put("refundTo", "UPI");
        ask.put("upi", "asha.rao@okaxis");
        assertThat(shopper.post("/api/shop/orders/" + number + "/return", ask)).hasStatusOk();
        var path = "/returns/" + number;
        packer.post(path + "/pickup", Map.of("courier", "Shiprocket", "tracking",
                "RT" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
        packer.post(path + "/received", Map.of("deliveryBack", deliveryBack));
    }

    private static String utr() {
        return "UTR" + ThreadLocalRandom.current().nextLong(100_000_000_000L, 999_999_999_999L);
    }

    /** The serial number at the end of a credit note number. */
    private static int serial(String number) {
        var m = NUMBER.matcher(number);
        assertThat(m.matches()).as(number).isTrue();
        return Integer.parseInt(m.group(2));
    }

    /** The words of a paper, each run of spaces and line ends as one space: a long note may go over two lines. */
    private static String text(byte[] pdf) {
        try (var doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The bytes of a file, after making sure it came. */
    private static byte[] file(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return answer.getResponse().getContentAsByteArray();
    }

    private static boolean none(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private Orders.Order order(String number) {
        return orders.withNumber(Orders.number(number).orElseThrow()).orElseThrow();
    }

    private Returns.Return returned(String number) {
        return returns.ofNumber(Orders.number(number).orElseThrow()).orElseThrow();
    }

    /** With these details of the seller, and the ones before after it. */
    private void selling(Map<String, String> changed, Runnable test) {
        var before = settings.seller();
        var prefix = settings.invoicePrefix();
        try {
            settings.change(changed);
            test.run();
        } finally {
            settings.change(Map.of("seller.legal-name", before.legalName(), "seller.address", before.address(),
                    "seller.gstin", before.gstin(), "seller.return-address", before.returnAddress(),
                    "invoice.prefix", prefix));
        }
    }

    /** With this HSN code and GST rate on the product of this choice, and the ones before after it. */
    private void taxed(long variant, String hsn, @Nullable BigDecimal rate, Runnable test) {
        long product = jdbc.sql("select product_id from product_variant where id = :id").param("id", variant)
                .query(Long.class).single();
        var before = new HashMap<String, Object>();
        jdbc.sql("select hsn, gst_rate from product where id = :id").param("id", product).query(rs -> {
            before.put("hsn", rs.getString("hsn"));
            before.put("rate", rs.getBigDecimal("gst_rate"));
        });
        try {
            jdbc.sql("update product set hsn = :hsn, gst_rate = :rate where id = :id")
                    .param("hsn", hsn).param("rate", rate, java.sql.Types.NUMERIC).param("id", product).update();
            test.run();
        } finally {
            jdbc.sql("update product set hsn = :hsn, gst_rate = :rate where id = :id")
                    .param("hsn", before.get("hsn")).param("rate", before.get("rate"), java.sql.Types.NUMERIC)
                    .param("id", product).update();
        }
    }

    /** The texts that came to a phone, newest first. */
    private List<String> texts(String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray()).get("texts").valueStream()
                .map(t -> t.get("body").asString()).toList();
    }

    private void keeping(long variant, Runnable test) {
        var before = stock.left(List.of(variant));
        try {
            test.run();
        } finally {
            jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
            while (orders.lapse() > 0) {
                // until none waits
            }
            before.forEach(stock::set);
        }
    }

    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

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

        /** Buys this many of a choice, delivered to Asha Rao in this state, and confirms the order. */
        String buy(long variant, int quantity, String phone, String state) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
            var cart = read(send(mvc.get().uri("/api/shop/cart")));
            var form = new LinkedHashMap<String, Object>(Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
                    "area", "", "city", "Bengaluru", "state", state, "pin", "560001"));
            form.put("key", UUID.randomUUID().toString());
            form.put("version", cart.get("version").asInt());
            form.put("total", cart.get("total").get("door").asString());
            form.put("phone", phone);
            var placed = read(post("/api/shop/orders", form));
            var number = placed.get("number").asString();
            if (!placed.get("status").asString().equals("CONFIRMED")) {
                var code = texts(phone).stream().map(ORDER_CODE::matcher).filter(Matcher::matches).findFirst()
                        .map(m -> m.group(1)).orElseThrow();
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code)));
            }
            return number;
        }

        /** Signs in with the code that came to this number: the orders it confirmed as a guest join its account. */
        void signIn(String phone) {
            assertThat(post("/api/shop/sign-in/code", Map.of("phone", phone))).hasStatusOk();
            var code = texts(phone).stream().map(SIGN_IN_CODE::matcher).filter(Matcher::matches).findFirst()
                    .map(m -> m.group(1)).orElseThrow();
            assertThat(post("/api/shop/sign-in", Map.of("phone", phone, "code", code))).hasStatusOk();
        }

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult creditNote(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number + "/credit-note"));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        JsonNode read(MvcTestResult answer) {
            return CreditNoteTests.this.read(answer);
        }

        /** The bytes of a file it downloaded, after making sure it came. */
        byte[] file(MvcTestResult answer) {
            return CreditNoteTests.file(answer);
        }
    }

    private JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }
}
