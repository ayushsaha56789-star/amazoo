package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.PUT;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;
import java.util.concurrent.ThreadLocalRandom;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.CommissionText;
import app.shop.catalogue.Catalogue;
import app.shop.sellers.Sellers;
import app.shop.sellers.Sellers.ContactForm;
import app.shop.staff.ActivityLog;
import app.shop.staff.SignedIn;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * How shoppers reach another seller: the seller writes it on their page of the admin website, nothing of theirs sells
 * before it is there, and the shop shows it on the seller's own page, which every product of theirs links to. Every
 * test is undone after it, the commission too.
 */
@ShopTest
@Transactional
class SellerContactTests {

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
    String mobile;
    String email;
    long application;
    long sellerRow;

    @BeforeEach
    void anApprovedSeller() {
        owner = Admin.owner(mvc, json, jdbc);
        mobile = "+919%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
        email = "reach" + mobile.substring(3) + "@example.com";
        application = sellers.apply(mobile, email, SellerPanelTests.form()).id();
        owner.post("/sellers/" + application + "/approve", Map.of());
        var approved = sellers.find(application).orElseThrow();
        sellerRow = approved.sellerId();
        seller = Admin.seller(mvc, json, jdbc, SignedIn.of(jdbc, approved.account()));
    }

    @Test
    void aSellerWritesHowShoppersReachThemAndTheShopShowsIt() {
        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("5")));
        assertThat(seller.get("/me").hasNonNull("contact")).isFalse();
        // nobody sees a page of the seller before they wrote how to reach them
        assertThat(mvc.get().uri("/api/shop/sellers/" + sellerRow)).hasStatus(HttpStatus.NOT_FOUND);

        var written = seller.put("/me/contact", new ContactForm(" 98765  43210 ", "Care@Test.Invalid",
                "www.Test.Invalid/Shop", "udyam-ka-01-0012345", "Test Officer", "Owner", "", "grievance@test.invalid"));
        assertThat(written.get("carePhone").asString()).isEqualTo("98765 43210");
        assertThat(written.get("careEmail").asString()).isEqualTo("care@test.invalid");
        assertThat(written.get("website").asString()).isEqualTo("https://www.test.invalid/Shop");
        assertThat(written.get("udyam").asString()).isEqualTo("UDYAM-KA-01-0012345");
        assertThat(seller.get("/me").get("contact")).isEqualTo(written);

        var page = shopPage(sellerRow);
        var shown = sellers.find(application).orElseThrow();
        assertThat(page.get("name").asString()).isEqualTo(shown.shownName());
        assertThat(page.get("business").asString()).isEqualTo("Zqs Metal Traders");
        assertThat(page.get("address").asString())
                .isEqualTo("Shop 9, 4th Cross, Jayanagar, Bengaluru, Karnataka 560011");
        assertThat(page.get("gstin").asString()).isEqualTo(shown.gstin());
        assertThat(page.get("udyam").asString()).isEqualTo("UDYAM-KA-01-0012345");
        assertThat(page.get("officerName").asString()).isEqualTo("Test Officer");
        assertThat(page.get("officerEmail").asString()).isEqualTo("grievance@test.invalid");
        assertThat(page.get("selling").asBoolean()).isTrue();
        assertThat(page.get("since").asString()).isEqualTo(LocalDate.now(ZoneId.of("Asia/Kolkata")).toString());
        // what is between the seller and the shop stays there: the mobile, the email, who we talk to, the bank
        assertThat(page.toString()).doesNotContain(mobile.substring(3), email, "Ravi Kumar", "ABCD0123456");
        assertThat(page.propertyNames()).doesNotContain("mobile", "email", "contactName", "pan", "holder", "bankLast4");

        // the log names what was written, never the numbers and addresses themselves
        assertThat(sentences()).anyMatch(s -> s.equals(shown.shownName() + " wrote how shoppers reach them: customer"
                + " care phone, customer care email, website, Udyam number, grievance officer, grievance officer's"
                + " phone and email."));
        assertThat(sentences()).noneMatch(s -> s.contains("98765") || s.contains("test.invalid"));

        // the same again changes nothing; one change is one line
        int lines = sentences().size();
        seller.put("/me/contact", new ContactForm("98765 43210", "care@test.invalid", "https://www.test.invalid/Shop",
                "UDYAM-KA-01-0012345", "Test Officer", "Owner", "", "grievance@test.invalid"));
        assertThat(sentences()).hasSize(lines);
        seller.put("/me/contact", new ContactForm("98765 43210", "help@test.invalid", "", "", "Test Officer", "Owner",
                "", "grievance@test.invalid"));
        assertThat(sentences()).hasSize(lines + 1).anyMatch(s -> s.equals(shown.shownName()
                + " changed how shoppers reach them: customer care email, website, Udyam number."));

        // a stopped seller's page stays, for the orders shoppers have from them, and says they sell no more
        owner.post("/sellers/" + application + "/stop", Map.of("reason", "Parcels went out late again and again."));
        assertThat(shopPage(sellerRow).get("selling").asBoolean()).isFalse();
    }

    @Test
    void theDetailsAreCheckedFieldByField() {
        var good = SellerPanelTests.contact();
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm("12345", good.careEmail(), "", "",
                good.officerName(), good.officerDesignation(), "", good.officerEmail()), "carePhone"))
                .startsWith("Please write a phone number of India");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm("", good.careEmail(), "", "",
                good.officerName(), good.officerDesignation(), "", good.officerEmail()), "carePhone"))
                .isEqualTo("Please write the phone number shoppers call.");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm(good.carePhone(), "care@", "", "",
                good.officerName(), good.officerDesignation(), "", good.officerEmail()), "careEmail"))
                .startsWith("This does not look like an email address");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm(good.carePhone(), good.careEmail(),
                "http://www.test.invalid", "", good.officerName(), good.officerDesignation(), "",
                good.officerEmail()), "website")).contains("It has to start with https.");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm(good.carePhone(), good.careEmail(),
                "javascript:alert(1)", "", good.officerName(), good.officerDesignation(), "", good.officerEmail()),
                "website")).startsWith("Please write the address of your website");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm(good.carePhone(), good.careEmail(), "",
                "UDYAM-KA-1-12345", good.officerName(), good.officerDesignation(), "", good.officerEmail()), "udyam"))
                .startsWith("A Udyam number looks like");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm(good.carePhone(), good.careEmail(), "", "",
                "", good.officerDesignation(), "", good.officerEmail()), "officerName"))
                .startsWith("Please write the full name");
        assertThat(seller.refused(PUT, "/me/contact", new ContactForm(good.carePhone(), good.careEmail(), "", "",
                good.officerName(), good.officerDesignation(), "", ""), "officerEmail"))
                .startsWith("Please write how shoppers reach the grievance officer");
        assertThat(seller.get("/me").hasNonNull("contact")).isFalse();
    }

    /**
     * The rule of who sells is written twice: in Java (Sellers.sells) and as SQL for the lists of products
     * (Catalogue.SELLS). Both say the same in every state a seller can be in.
     */
    @Test
    void javaAndSqlAgreeOnWhoSells() throws ReflectiveOperationException {
        var field = Catalogue.class.getDeclaredField("SELLS");
        field.setAccessible(true);
        var sql = (String) field.get(null);
        long shop = jdbc.sql("select min(id) from seller").query(Long.class).single();
        LongFunction<Boolean> inSql = id -> jdbc
                .sql("select " + sql + " from seller s where s.id = :id").param("id", id).query(Boolean.class).single();

        // no commission, no contact
        assertThat(sellers.sells(sellerRow)).isFalse().isEqualTo(inSql.apply(sellerRow));
        // a contact, still no commission
        seller.put("/me/contact", SellerPanelTests.contact());
        assertThat(sellers.sells(sellerRow)).isFalse().isEqualTo(inSql.apply(sellerRow));
        // both
        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("5")));
        assertThat(sellers.sells(sellerRow)).isTrue().isEqualTo(inSql.apply(sellerRow));
        // the commission, but the contact taken away
        jdbc.sql("delete from seller_contact where seller_id = :id").param("id", sellerRow).update();
        assertThat(sellers.sells(sellerRow)).isFalse().isEqualTo(inSql.apply(sellerRow));
        // stopped, with both
        seller.put("/me/contact", SellerPanelTests.contact());
        owner.post("/sellers/" + application + "/stop", Map.of("reason", "Parcels went out late again and again."));
        assertThat(sellers.sells(sellerRow)).isFalse().isEqualTo(inSql.apply(sellerRow));
        // the shop's own row sells in every state, and has no page of a seller: the help page says who it is
        assertThat(sellers.sells(shop)).isTrue().isEqualTo(inSql.apply(shop));
        assertThat(mvc.get().uri("/api/shop/sellers/" + shop)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/api/shop/sellers/999999999")).hasStatus(HttpStatus.NOT_FOUND);
    }

    private JsonNode shopPage(long id) {
        var answer = mvc.get().uri("/api/shop/sellers/" + id).exchange();
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private List<String> sentences() {
        return log.read(null, "seller", application, null).stream().map(e -> e.sentence()).toList();
    }
}
