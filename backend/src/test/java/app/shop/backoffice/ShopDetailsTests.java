package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.PUT;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.ShopDetailsText;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The details of the shop that its invoices print, as the owner writes them. Every test is undone after it. */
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
                .isEqualTo("Please write 1 to 4 capital letters or digits, such as AZ.");
        assertThat(owner.refused(PUT, "/shop-details", details("", "", "", ""), "invoicePrefix"))
                .isEqualTo("Please write 1 to 4 capital letters or digits, such as AZ.");

        // without a GSTIN the invoices name the shop, so nothing else is needed
        var plain = owner.put("/shop-details", details("", "", "", "AZ"));
        assertThat(plain.get("gstin").asString()).isEmpty();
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
