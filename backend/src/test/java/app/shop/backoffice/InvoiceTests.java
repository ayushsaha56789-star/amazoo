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
import app.shop.orders.Invoices;
import app.shop.orders.Invoices.Split;
import app.shop.orders.Orders;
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
 * Invoices and labels. An order gets its invoice when it is packed, with the next number of the financial year; the
 * shopper downloads it from their order, and who packs prints it with the label of the parcel. With a GSTIN it is a
 * tax invoice, the tax split by where the parcel goes. An invoice keeps the seller of its day, and an order cancelled
 * after packing keeps its invoice, marked cancelled.
 */
@ShopTest
class InvoiceTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern NUMBER = Pattern.compile("([A-Z0-9]{1,3})/(\\d{2}-\\d{2})/(\\d{6})");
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
    Invoices invoices;

    @Autowired
    Settings settings;

    @Test
    void packingMakesTheNextInvoiceAndTheShopperDownloadsIt() {
        long mug = mug();
        keeping(mug, () -> {
            var shopper = new Browser();
            var first = shopper.buy(mug, 1, phone(), "Karnataka");
            var second = shopper.buy(mug, 2, phone(), "Karnataka");
            var waiting = shopper.buy(mug, 1, phone(), "Karnataka");
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);

            // before packing there is none, and nothing to print
            assertThat(none(shopper.read(shopper.page(first)).path("invoice"))).isTrue();
            assertThat(shopper.invoice(first)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(none(packer.get("/orders/" + first).path("invoice"))).isTrue();
            assertThat(packer.send(HttpMethod.GET, "/orders/" + first + "/invoice", null))
                    .hasStatus(HttpStatus.NOT_FOUND);
            assertThat(packer.refused(HttpMethod.GET, "/orders/" + first + "/label", null, "step"))
                    .isEqualTo("Please mark it as packed first: that makes its invoice and its label.");

            // packed, each gets the next number of this financial year
            var one = packer.post("/orders/" + first + "/packed", Map.of()).get("invoice").asString();
            var two = packer.post("/orders/" + second + "/packed", Map.of()).get("invoice").asString();
            var a = NUMBER.matcher(one);
            var b = NUMBER.matcher(two);
            assertThat(a.matches()).as(one).isTrue();
            assertThat(b.matches()).as(two).isTrue();
            assertThat(a.group(1)).isEqualTo("AZ");
            assertThat(a.group(2)).isEqualTo(Invoices.year(Instant.now()));
            assertThat(Integer.parseInt(b.group(3))).isEqualTo(Integer.parseInt(a.group(3)) + 1);
            assertThat(packer.get("/orders/" + first).get("invoice").asString()).isEqualTo(one);

            // the shopper sees it on the order and in the list, and downloads it
            assertThat(shopper.read(shopper.page(first)).get("invoice").asString()).isEqualTo(one);
            var listed = shopper.read(shopper.send(mvc.get().uri("/api/shop/orders"))).valueStream()
                    .filter(o -> o.get("number").asString().equals(second)).findFirst().orElseThrow();
            assertThat(listed.get("invoice").asString()).isEqualTo(two);
            assertThat(none(shopper.read(shopper.page(waiting)).path("invoice"))).isTrue();

            var answer = shopper.invoice(first);
            assertThat(answer).hasStatusOk();
            var response = answer.getResponse();
            assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PDF_VALUE);
            assertThat(response.getHeader(HttpHeaders.CONTENT_DISPOSITION))
                    .isEqualTo("attachment; filename=\"invoice-" + one.replace('/', '-') + ".pdf\"");
            assertThat(response.getHeader(HttpHeaders.CACHE_CONTROL)).contains("no-store");
            var text = text(response.getContentAsByteArray());
            assertThat(text).contains(settings.shopName(), "Sold by", one, first, "Asha Rao", "560001",
                    "Bengaluru", "Karnataka 560001", "Cash on delivery", "Rupees ", " Only",
                    "This invoice is made by computer and needs no signature.");
            assertThat(text).doesNotContain("Tax invoice", "GST");

            // what the shopper paid is what the invoice says
            var order = order(first);
            var bill = invoices.bill(order).orElseThrow();
            assertThat(bill.split()).isEqualTo(Split.NONE);
            assertThat(bill.totals().amount()).isEqualByComparingTo(order.total());
            var total = Rupees.of(order.total());
            assertThat(text).contains(total.contains(".") ? total : total + ".00");

            // nobody else gets it, nor one of another browser
            assertThat(new Browser().invoice(first)).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(packer.send(HttpMethod.GET, "/orders/" + waiting + "/invoice", null))
                    .hasStatus(HttpStatus.NOT_FOUND);
        });
    }

    @Test
    void aRegisteredSellerSplitsTheTaxByWhereTheParcelGoes() {
        long mug = mug();
        keeping(mug, () -> selling(Map.of("seller.legal-name", "Asha Traders Private Limited",
                "seller.address", "No. 5, MG Road\nBengaluru, Karnataka 560001", "seller.gstin", KARNATAKA), () -> taxed(
                mug, "6912", new BigDecimal("18"), () -> {
                    var shopper = new Browser();
                    var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);

                    // in the seller's own state: central and state tax, half each
                    var near = shopper.buy(mug, 1, phone(), "Karnataka");
                    packer.post("/orders/" + near + "/packed", Map.of());
                    var bill = invoices.bill(order(near)).orElseThrow();
                    assertThat(bill.split()).isEqualTo(Split.STATE);
                    assertThat(bill.placeOfSupply()).isEqualTo("Karnataka (29)");
                    assertThat(bill.invoice().seller().gstin()).isEqualTo(KARNATAKA);
                    for (var row : bill.rows()) {
                        assertThat(row.rate()).isEqualByComparingTo("18");
                        assertThat(row.central()).isEqualByComparingTo(row.state()).isPositive();
                        assertThat(row.integrated()).isZero();
                        assertThat(row.taxable().add(row.central()).add(row.state())).isEqualByComparingTo(row.amount());
                    }
                    assertThat(bill.rows().getFirst().hsn()).isEqualTo("6912");
                    assertThat(bill.totals().amount()).isEqualByComparingTo(order(near).total());
                    assertThat(bill.totals().taxable().add(bill.totals().central()).add(bill.totals().state()))
                            .isEqualByComparingTo(bill.totals().amount());
                    var text = text(shopper.file(shopper.invoice(near)));
                    assertThat(text).contains("Tax invoice", "Asha Traders Private Limited", "No. 5, MG Road",
                            "GSTIN " + KARNATAKA, "Karnataka (29)", "6912", "18%", "CGST", "SGST",
                            "Tax payable on reverse charge", "The prices include GST.").doesNotContain("IGST");

                    // to another state: integrated tax
                    var far = shopper.buy(mug, 1, phone(), "Maharashtra");
                    packer.post("/orders/" + far + "/packed", Map.of());
                    var across = invoices.bill(order(far)).orElseThrow();
                    assertThat(across.split()).isEqualTo(Split.INTEGRATED);
                    assertThat(across.placeOfSupply()).isEqualTo("Maharashtra (27)");
                    assertThat(across.totals().central()).isZero();
                    assertThat(across.totals().taxable().add(across.totals().integrated()))
                            .isEqualByComparingTo(across.totals().amount());
                    assertThat(text(shopper.file(shopper.invoice(far)))).contains("IGST", "Maharashtra (27)")
                            .doesNotContain("CGST", "SGST");

                    // in a union territory without a legislature: union territory tax instead of state tax
                    settings.change(Map.of("seller.gstin", "04ABCDE1234F1Z5"));
                    var territory = shopper.buy(mug, 1, phone(), "Chandigarh");
                    packer.post("/orders/" + territory + "/packed", Map.of());
                    assertThat(invoices.bill(order(territory)).orElseThrow().split()).isEqualTo(Split.TERRITORY);
                    assertThat(text(shopper.file(shopper.invoice(territory)))).contains("CGST", "UTGST",
                            "Chandigarh (04)").doesNotContain("SGST", "IGST");

                    // the invoice made before keeps the seller of its day
                    assertThat(text(shopper.file(shopper.invoice(near)))).contains("GSTIN " + KARNATAKA);
                })));
    }

    @Test
    void withAGstinAThingWithoutItsRateIsNotPacked() {
        long mug = mug();
        keeping(mug, () -> selling(Map.of("seller.gstin", KARNATAKA), () -> taxed(mug, "", null, () -> {
            var number = new Browser().buy(mug, 1, phone(), "Karnataka");
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            int years = jdbc.sql("select coalesce(sum(last), 0) from invoice_year").query(Integer.class).single();

            assertThat(packer.refused(HttpMethod.POST, "/orders/" + number + "/packed", Map.of(), "step"))
                    .endsWith(" has no GST rate yet, so its invoice cannot be made. Please ask the owner to add the GST"
                            + " rate to the product, then pack the order.");
            assertThat(packer.get("/orders/" + number).get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(invoices.of(order(number).id())).isEmpty();
            assertThat(jdbc.sql("select coalesce(sum(last), 0) from invoice_year").query(Integer.class).single())
                    .isEqualTo(years);
        })));
    }

    @Test
    void aCancelledOrderKeepsItsInvoiceAndItsNumberIsNotUsedAgain() {
        long mug = mug();
        keeping(mug, () -> selling(Map.of("seller.legal-name", "First Name Traders"), () -> {
            var shopper = new Browser();
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            var cancelled = shopper.buy(mug, 1, phone(), "Karnataka");
            var made = packer.post("/orders/" + cancelled + "/packed", Map.of()).get("invoice").asString();

            // the seller's name changes after it was made: the invoice keeps the name of its day
            settings.change(Map.of("seller.legal-name", "Second Name Traders"));
            packer.post("/orders/" + cancelled + "/cancel", Map.of("reason", "The mug broke while packing."));
            var page = shopper.read(shopper.page(cancelled));
            assertThat(page.get("status").asString()).isEqualTo("CANCELLED");
            assertThat(page.get("invoice").asString()).isEqualTo(made);
            var text = text(shopper.file(shopper.invoice(cancelled)));
            assertThat(text).contains(made, "CANCELLED", "First Name Traders", "nothing is to be paid.")
                    .doesNotContain("Second Name Traders");
            assertThat(invoices.of(order(cancelled).id()).orElseThrow().cancelledAt()).isNotNull();
            assertThat(packer.refused(HttpMethod.GET, "/orders/" + cancelled + "/label", null, "step"))
                    .isEqualTo("This order was cancelled, so its parcel is not sent.");

            // the next one takes the next number, with the seller of its own day; the longest start of a number
            // still makes one of the 16 letters the law allows, and the numbers of the year go on
            settings.change(Map.of("invoice.prefix", "ABC"));
            var next = shopper.buy(mug, 1, phone(), "Karnataka");
            var after = packer.post("/orders/" + next + "/packed", Map.of()).get("invoice").asString();
            assertThat(after).startsWith("ABC/").hasSize(16);
            assertThat(serial(after)).isEqualTo(serial(made) + 1);
            assertThat(text(shopper.file(shopper.invoice(next)))).contains("Second Name Traders");
        }));
    }

    @Test
    void theLabelSaysWhereWhatToCollectAndWhereItGoesBack() {
        long mug = mug();
        keeping(mug, () -> selling(Map.of("seller.legal-name", "Asha Traders Private Limited", "seller.address",
                "No. 5, MG Road, Bengaluru 560001", "seller.return-address",
                "Returns desk, Unit 4, Peenya Industrial Area, Bengaluru 560058"), () -> {
            var shopper = new Browser();
            var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING);
            var number = shopper.buy(mug, 2, phone(), "Karnataka");
            var invoice = packer.post("/orders/" + number + "/packed", Map.of()).get("invoice").asString();

            var answer = packer.send(HttpMethod.GET, "/orders/" + number + "/label", null);
            assertThat(answer).hasStatusOk();
            var response = answer.getResponse();
            assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PDF_VALUE);
            assertThat(response.getHeader(HttpHeaders.CONTENT_DISPOSITION))
                    .isEqualTo("attachment; filename=\"label-" + number + ".pdf\"");
            var pdf = response.getContentAsByteArray();
            try (var doc = Loader.loadPDF(pdf)) {
                assertThat(doc.getNumberOfPages()).isOne();
                assertThat(doc.getPage(0).getMediaBox().getWidth()).isEqualTo(288f);
                assertThat(doc.getPage(0).getMediaBox().getHeight()).isEqualTo(432f);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            assertThat(text(pdf)).contains(settings.shopName(), "CASH ON DELIVERY", "Deliver to", "Asha Rao",
                    "Flat 12, Lake View", "Bengaluru, Karnataka", "560001", "Phone +91 ", "CASH TO COLLECT", "2 things",
                    Rupees.of(order(number).total()), "Order " + number, "Invoice " + invoice,
                    "Asha Traders Private Limited", "Peenya Industrial Area").doesNotContain("MG Road");

            // the invoice prints for the box too, and once delivered there is no label to print
            assertThat(packer.send(HttpMethod.GET, "/orders/" + number + "/invoice", null)).hasStatusOk();
            packer.post("/orders/" + number + "/shipped", Map.of("courier", "Delhivery", "tracking",
                    "IN" + ThreadLocalRandom.current().nextInt(10_000_000, 99_999_999)));
            assertThat(packer.send(HttpMethod.GET, "/orders/" + number + "/label", null)).hasStatusOk();
            packer.post("/orders/" + number + "/out", Map.of());
            packer.post("/orders/" + number + "/delivered", Map.of());
            assertThat(packer.refused(HttpMethod.GET, "/orders/" + number + "/label", null, "step"))
                    .isEqualTo("This order was delivered already.");
        }));
    }

    @Test
    void whoKeepsTheMoneyReadsTheInvoiceButNotTheLabel() {
        long mug = mug();
        keeping(mug, () -> {
            var number = new Browser().buy(mug, 1, phone(), "Karnataka");
            var owner = Admin.owner(mvc, json, jdbc);
            owner.with(Role.PACKING).post("/orders/" + number + "/packed", Map.of());
            var invoice = "/orders/" + number + "/invoice";
            var label = "/orders/" + number + "/label";

            var money = owner.with(Role.MONEY);
            assertThat(money.send(HttpMethod.GET, invoice, null)).hasStatusOk();
            assertThat(money.send(HttpMethod.GET, label, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(money.send(HttpMethod.GET, "/orders/" + number, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.with(Role.PRODUCTS).send(HttpMethod.GET, invoice, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(owner.nobody().send(HttpMethod.GET, invoice, null)).hasStatus(HttpStatus.UNAUTHORIZED);
        });
    }

    /** The serial number at the end of an invoice number. */
    private static int serial(String number) {
        var m = NUMBER.matcher(number);
        assertThat(m.matches()).as(number).isTrue();
        return Integer.parseInt(m.group(3));
    }

    private static String text(byte[] pdf) {
        try (var doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean none(JsonNode node) {
        return node.isMissingNode() || node.isNull();
    }

    private Orders.Order order(String number) {
        return orders.withNumber(Orders.number(number).orElseThrow()).orElseThrow();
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

        MvcTestResult page(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number));
        }

        MvcTestResult invoice(String number) {
            return send(mvc.get().uri("/api/shop/orders/" + number + "/invoice"));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        JsonNode read(MvcTestResult answer) {
            return InvoiceTests.this.read(answer);
        }

        /** The bytes of a file it downloaded, after making sure it came. */
        byte[] file(MvcTestResult answer) {
            assertThat(answer).hasStatusOk();
            return answer.getResponse().getContentAsByteArray();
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
