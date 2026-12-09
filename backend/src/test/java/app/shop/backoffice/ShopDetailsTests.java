package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PUT;

import java.math.BigDecimal;
import java.util.List;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.CareDetails;
import app.shop.backoffice.Forms.CommissionText;
import app.shop.backoffice.Forms.ShopDetailsText;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;
import app.shop.staff.Role;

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
 * The details of the shop that its invoices print, and how shoppers reach a person, as the owner writes them. Every
 * test is undone after it.
 */
@ShopTest
@Transactional
class ShopDetailsTests {

    /** Made up, with the right last character: the GST network works it out from the 14 before it. */
    static final String KARNATAKA = "29ABCDE1234F1ZW";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    @Autowired
    ActivityLog log;

    Admin owner;

    @BeforeEach
    void start() {
        owner = Admin.owner(mvc, json, jdbc);
    }

    static ShopDetailsText details(String legalName, String address, String gstin, String prefix) {
        return new ShopDetailsText(legalName, address, gstin, "", prefix);
    }

    @Test
    void theOwnerWritesWhoSellsAndTheInvoicesNameThem() {
        var before = owner.get("/shop-details");
        assertThat(before.get("shopName").asString()).isEqualTo(settings.shopName());
        int withoutRate = jdbc.sql("select count(*) from product where state = 'live' and gst_rate is null")
                .query(Integer.class).single();
        assertThat(before.get("withoutRate").asInt()).isEqualTo(withoutRate);

        var saved = owner.put("/shop-details", new ShopDetailsText("  Zq   Traders  Private Limited ",
                " No. 5, MG Road \n\n  Bengaluru,  Karnataka 560001 ", " 29abcde 1234f1zw ", "Back Lane 1\nBengaluru 560002",
                " zq "));
        assertThat(saved.get("legalName").asString()).isEqualTo("Zq Traders Private Limited");
        assertThat(saved.get("address").asString()).isEqualTo("No. 5, MG Road\nBengaluru, Karnataka 560001");
        assertThat(saved.get("gstin").asString()).isEqualTo(KARNATAKA);
        assertThat(saved.get("returnAddress").asString()).isEqualTo("Back Lane 1\nBengaluru 560002");
        assertThat(saved.get("invoicePrefix").asString()).isEqualTo("ZQ");
        assertThat(settings.seller().gstin()).isEqualTo(KARNATAKA);
        assertThat(settings.invoicePrefix()).isEqualTo("ZQ");

        var entries = log.read(null, "shop", 0L, null);
        assertThat(entries).first().satisfies(e -> {
            assertThat(e.sentence()).isEqualTo("Changed the details of the shop.");
            assertThat(e.changes()).contains(new Change("GSTIN", before.get("gstin").asString(), KARNATAKA),
                    new Change("Address", Phrases.brief(before.get("address").asString()),
                            "No. 5, MG Road Bengaluru, Karnataka 560001"),
                    new Change("Invoice numbers start with", before.get("invoicePrefix").asString(), "ZQ"));
        });

        // the same again changes nothing, and writes nothing
        owner.put("/shop-details", new ShopDetailsText("Zq Traders Private Limited",
                "No. 5, MG Road\nBengaluru, Karnataka 560001", KARNATAKA, "Back Lane 1\nBengaluru 560002", "ZQ"));
        assertThat(log.read(null, "shop", 0L, null)).hasSameSizeAs(entries);
    }

    @Test
    void aGstinThatIsNotRightIsRefusedWithWhatIsWrong() {
        assertThat(owner.refused(PUT, "/shop-details", details("Zq Traders", "Bengaluru", "29ABCDE1234F1Z5", "AZ"), "gstin"))
                .isEqualTo("A letter or digit of this GSTIN is wrong: its last one does not fit the others. Please copy it"
                        + " again from the GST certificate.");
        assertThat(owner.refused(PUT, "/shop-details", details("Zq Traders", "Bengaluru", "29ABCDE1234F1Z", "AZ"), "gstin"))
                .startsWith("A GSTIN has 15 letters and digits, and this one has 14.");
        assertThat(owner.refused(PUT, "/shop-details", details("Zq Traders", "Bengaluru", "29ABCDE1234F1Y5", "AZ"), "gstin"))
                .startsWith("This does not look like a GSTIN");
        assertThat(owner.refused(PUT, "/shop-details", details("Zq Traders", "Bengaluru", "00ABCDE1234F1Z5", "AZ"), "gstin"))
                .startsWith("A GSTIN starts with the code of its state, and 00 is not one.");
        assertThat(owner.refused(PUT, "/shop-details", details("", "Bengaluru", KARNATAKA, "AZ"), "legalName"))
                .startsWith("A tax invoice names the seller as the GST certificate does.");
        assertThat(owner.refused(PUT, "/shop-details", details("Zq Traders", " \n ", KARNATAKA, "AZ"), "address"))
                .startsWith("A tax invoice gives the address of the seller");
        assertThat(owner.refused(PUT, "/shop-details", details("", "", "", "AZ/1"), "invoicePrefix"))
                .isEqualTo("Please write 1 to 3 capital letters or digits, such as AZ.");
        assertThat(owner.refused(PUT, "/shop-details", details("", "", "", ""), "invoicePrefix"))
                .isEqualTo("Please write 1 to 3 capital letters or digits, such as AZ.");
        // four would make a number of 17 letters: ABCD/26-27/000001
        assertThat(owner.refused(PUT, "/shop-details", details("", "", "", "ABCD"), "invoicePrefix"))
                .isEqualTo("Please write 1 to 3 capital letters or digits, such as AZ.");
        // the credit notes have that one: an invoice and a credit note never share a number
        assertThat(owner.refused(PUT, "/shop-details", details("", "", "", " cn "), "invoicePrefix"))
                .isEqualTo("Credit notes start with CN, so invoices may not. Please write other letters, such as AZ.");

        // without a GSTIN the invoices name the shop, so nothing else is needed
        var plain = owner.put("/shop-details", details("", "", "", "AZ"));
        assertThat(plain.get("gstin").asString()).isEmpty();
    }

    @Test
    void theCommissionIsNotSetUntilTheOwnerSetsItAndOnlyTheOwnerMay() {
        // the shop starts without one: no figure comes with it, so nothing of other sellers is on sale
        assertThat(none(owner.get("/shop-details/commission"))).isTrue();
        assertThat(settings.commission()).isEmpty();

        // a made-up percent, for this test only
        var saved = owner.put("/shop-details/commission", new CommissionText(new BigDecimal("7.50")));
        assertThat(saved.get("percent").decimalValue()).isEqualByComparingTo("7.5");
        assertThat(settings.commission()).get().isEqualTo(new BigDecimal("7.5"));
        assertThat(log.read(null, "shop", 0L, null)).first().satisfies(e -> {
            assertThat(e.sentence()).isEqualTo("Set the commission of other sellers.");
            assertThat(e.changes()).containsExactly(new Change("Commission", "", "7.5%"));
        });

        // the same again writes nothing
        int entries = log.read(null, "shop", 0L, null).size();
        owner.put("/shop-details/commission", new CommissionText(new BigDecimal("7.5")));
        assertThat(log.read(null, "shop", 0L, null)).hasSize(entries);

        // taken away, it is not set again
        assertThat(none(owner.put("/shop-details/commission", new CommissionText(null)))).isTrue();
        assertThat(settings.commission()).isEmpty();
        assertThat(log.read(null, "shop", 0L, null)).first().satisfies(e -> {
            assertThat(e.sentence()).isEqualTo("Took the commission away: nothing of other sellers is on sale.");
            assertThat(e.changes()).containsExactly(new Change("Commission", "7.5%", ""));
        });

        for (var wrong : List.of("0", "-1", "100", "7.555", "250")) {
            assertThat(owner.refused(PUT, "/shop-details/commission", new CommissionText(new BigDecimal(wrong)), "percent"))
                    .as(wrong).isEqualTo(ShopDetailsDesk.PERCENT);
        }

        // only the owner sees it and sets it
        var prices = owner.with(Role.PRICES, Role.PRODUCTS, Role.MONEY);
        assertThat(prices.send(GET, "/shop-details/commission", null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(prices.send(PUT, "/shop-details/commission", new CommissionText(BigDecimal.ONE)))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(settings.commission()).isEmpty();
    }

    private static boolean none(JsonNode commission) {
        return commission.path("percent").isNull() || commission.path("percent").isMissingNode();
    }

    static CareDetails care(String officerName, String officerDesignation, String officerPhone, String officerEmail) {
        return new CareDetails("", "", "", officerName, officerDesignation, officerPhone, officerEmail);
    }

    @Test
    void theOwnerWritesHowShoppersReachAPersonAndTheHelpPageShowsIt() {
        var before = owner.get("/shop-details/help");
        var saved = owner.put("/shop-details/help", new CareDetails(" +91 80  4123 4567 ", " Help@Zq.Example ",
                " Monday to Saturday,  10 am to 6 pm ", "  Asha   Rao ", " Customer care  manager ", " 98765-43210 ", ""));
        assertThat(saved.get("phone").asString()).isEqualTo("+91 80 4123 4567");
        assertThat(saved.get("email").asString()).isEqualTo("help@zq.example");
        assertThat(saved.get("hours").asString()).isEqualTo("Monday to Saturday, 10 am to 6 pm");
        assertThat(saved.get("officerName").asString()).isEqualTo("Asha Rao");
        assertThat(saved.get("officerDesignation").asString()).isEqualTo("Customer care manager");
        assertThat(saved.get("officerPhone").asString()).isEqualTo("98765-43210");
        assertThat(saved.get("officerEmail").asString()).isEmpty();

        var entries = log.read(null, "shop", 0L, null);
        assertThat(entries).first().satisfies(e -> {
            assertThat(e.sentence()).isEqualTo("Changed how shoppers reach a person.");
            assertThat(e.changes()).contains(
                    new Change("Grievance officer", Phrases.brief(before.get("officerName").asString()), "Asha Rao"),
                    new Change("Customer care email", Phrases.brief(before.get("email").asString()), "help@zq.example"));
        });

        // shoppers see it on the help page, with the name of the shop until the owner writes the legal name
        var answer = mvc.get().uri("/api/shop/help").exchange();
        assertThat(answer).hasStatusOk();
        var help = json.readTree(answer.getResponse().getContentAsByteArray());
        var legalName = settings.seller().legalName();
        assertThat(help.get("seller").asString()).isEqualTo(legalName.isEmpty() ? settings.shopName() : legalName);
        assertThat(help.get("carePhone").asString()).isEqualTo("+91 80 4123 4567");
        assertThat(help.get("careHours").asString()).isEqualTo("Monday to Saturday, 10 am to 6 pm");
        assertThat(help.get("officerName").asString()).isEqualTo("Asha Rao");
        assertThat(help.get("officerPhone").asString()).isEqualTo("98765-43210");

        // the same again changes nothing, and writes nothing
        owner.put("/shop-details/help", new CareDetails("+91 80 4123 4567", "help@zq.example",
                "Monday to Saturday, 10 am to 6 pm", "Asha Rao", "Customer care manager", "98765-43210", ""));
        assertThat(log.read(null, "shop", 0L, null)).hasSameSizeAs(entries);
    }

    @Test
    void aGrievanceOfficerNeedsANameADesignationAndAWayToReachThem() {
        assertThat(owner.refused(PUT, "/shop-details/help", care("", "Customer care manager", "", ""), "officerName"))
                .isEqualTo("Please write the name of the grievance officer.");
        assertThat(owner.refused(PUT, "/shop-details/help", care("", "", "", "asha@zq.example"), "officerName"))
                .isEqualTo("Please write the name of the grievance officer.");
        assertThat(owner.refused(PUT, "/shop-details/help", care("Asha Rao", " ", "98765 43210", ""), "officerDesignation"))
                .startsWith("The rules ask to show what the grievance officer is in the shop.");
        assertThat(owner.refused(PUT, "/shop-details/help", care("Asha Rao", "Manager", "", ""), "officerEmail"))
                .startsWith("Please write how shoppers reach the grievance officer");
        assertThat(owner.refused(PUT, "/shop-details/help", care("Asha Rao", "Manager", "", "asha at zq"), "officerEmail"))
                .isEqualTo("This does not look like an email address, such as help@example.com.");
        assertThat(owner.refused(PUT, "/shop-details/help", care("Asha Rao", "Manager", "12345", ""), "officerPhone"))
                .isEqualTo(ShopDetailsDesk.NOT_A_PHONE);
        assertThat(owner.refused(PUT, "/shop-details/help",
                new CareDetails("5876543210", "", "", "", "", "", ""), "phone")).isEqualTo(ShopDetailsDesk.NOT_A_PHONE);

        // phones of India as people write them: mobiles, landlines with their area code, and toll-free numbers
        for (var phone : new String[] {"98765 43210", "+91 98765 43210", "+91-80-4123-4567", "080 4123 4567",
                "(080) 41234567", "1800 123 4567", "1800-123-4567"}) {
            assertThat(owner.put("/shop-details/help", new CareDetails(phone, "", "", "", "", "", ""))
                    .get("phone").asString()).isEqualTo(phone);
        }
        // everything may be empty until the owner writes it
        assertThat(owner.put("/shop-details/help", new CareDetails("", "", "", "", "", "", "")).get("phone").asString())
                .isEmpty();
    }

    @Test
    void theLastCharacterOfAGstinIsWorkedOutFromTheOthers() {
        assertThat(ShopDetailsDesk.checkCharacter("29ABCDE1234F1Z")).isEqualTo('W');
        assertThat(ShopDetailsDesk.checkCharacter("04ABCDE1234F1Z")).isEqualTo('8');
        assertThat(ShopDetailsDesk.wrongGstin(KARNATAKA)).isNull();
        assertThat(ShopDetailsDesk.wrongGstin("04ABCDE1234F1Z8")).isNull();
        assertThat(ShopDetailsDesk.wrongGstin("04ABCDE1234F1Z9")).isNotNull();
        // two characters swapped are found too
        assertThat(ShopDetailsDesk.wrongGstin("29ABCED1234F1ZW")).isNotNull();
    }
}
