package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PUT;

import java.util.Map;

import app.shop.ShopTest;
import app.shop.backoffice.Forms.TextRegistrationText;
import app.shop.messages.SmsText;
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
 * The texts of the shop as the owner registers them on the DLT platform: the words to register, and the IDs the
 * platform gives back, written in the admin. Every test is undone after it.
 */
@ShopTest
@Transactional
class TextsTests {

    private static final String PATH = "/shop-details/texts";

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

    private static JsonNode text(JsonNode page, String key) {
        return Admin.each(page.get("texts")).filter(t -> t.get("key").asString().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void theOwnerWritesWhatTheDltPlatformGaveAndEveryChangeIsLogged() {
        var shop = settings.shopName();
        var before = owner.get(PATH);
        assertThat(before.get("texts")).hasSize(SmsText.values().length);
        var signIn = before.get("texts").get(0);
        assertThat(signIn.get("key").asString()).isEqualTo("SIGN_IN_CODE");
        assertThat(signIn.get("title").asString()).isEqualTo("Sign-in code");
        assertThat(signIn.get("type").asString()).isEqualTo("Service Implicit");
        assertThat(signIn.get("words").asString()).isEqualTo("{#var#} is your " + shop + " sign-in code. It works for 10"
                + " minutes. Nobody from " + shop + " will ever ask you for it.");
        assertThat(signIn.get("example").asString()).startsWith("123456 is your " + shop + " sign-in code.");
        // the tests show their messages in a test inbox, and have no services to send through
        var sending = before.get("sending");
        assertThat(sending.get("testInbox").asBoolean()).isTrue();
        assertThat(sending.get("sms").asBoolean()).isFalse();
        assertThat(sending.get("email").asBoolean()).isFalse();
        assertThat(sending.get("onlyTo")).isEmpty();

        var saved = owner.put(PATH, new TextRegistrationText(" amazoo ", "1201 1234 5678 9012 345",
                Map.of("ORDER_PLACED", " 1207 1000 0000 0000 001 ", "BACK_IN_STOCK", "1207100000000000002",
                        "SIGN_IN_CODE", "", "NOT_A_TEXT", "1207100000000000009")));
        assertThat(saved.get("header").asString()).isEqualTo("AMAZOO");
        assertThat(saved.get("entity").asString()).isEqualTo("1201123456789012345");
        assertThat(settings.sender()).isEqualTo(new Settings.Sender("AMAZOO", "1201123456789012345"));
        var placed = text(saved, "ORDER_PLACED");
        assertThat(placed.get("templateId").asString()).isEqualTo("1207100000000000001");
        assertThat(placed.get("state").asString()).isEqualTo("REGISTERED");
        assertThat(placed.has("registeredAt")).isTrue();
        assertThat(text(saved, "BACK_IN_STOCK").get("type").asString()).isEqualTo("Service Explicit");
        assertThat(text(saved, "PRICE_DOWN").get("type").asString()).isEqualTo("Service Explicit");
        var notYet = text(saved, "SIGN_IN_CODE");
        assertThat(notYet.get("templateId").asString()).isEmpty();
        assertThat(notYet.get("state").asString()).isEqualTo("NOT_REGISTERED");
        assertThat(notYet.has("registeredAt")).isFalse();

        var entries = log.read(null, "shop", 0L, null);
        assertThat(entries).first().satisfies(e -> {
            assertThat(e.sentence()).isEqualTo("Changed the registration of the texts.");
            assertThat(e.changes()).contains(
                    new Change("Sender ID", Phrases.brief(before.get("header").asString()), "AMAZOO"),
                    new Change("Template ID of \"Order placed\"", "", "1207100000000000001"));
        });

        // the same again changes nothing, and writes nothing
        owner.put(PATH, new TextRegistrationText("AMAZOO", "1201123456789012345",
                Map.of("ORDER_PLACED", "1207100000000000001", "BACK_IN_STOCK", "1207100000000000002")));
        assertThat(log.read(null, "shop", 0L, null)).hasSameSizeAs(entries);

        // a new name of the shop changes the words of every text: each is registered again, with a new template ID
        settings.change(Map.of("shop.name", "Zoomart"));
        var renamed = owner.get(PATH);
        assertThat(text(renamed, "ORDER_PLACED").get("state").asString()).isEqualTo("CHANGED");
        assertThat(text(renamed, "ORDER_PLACED").get("words").asString()).startsWith("Zoomart: order {#var#} is placed.");
        var again = owner.put(PATH, new TextRegistrationText("AMAZOO", "1201123456789012345",
                Map.of("ORDER_PLACED", "1207100000000000003", "BACK_IN_STOCK", "1207100000000000002")));
        assertThat(text(again, "ORDER_PLACED").get("state").asString()).isEqualTo("REGISTERED");
        assertThat(text(again, "BACK_IN_STOCK").get("state").asString()).isEqualTo("CHANGED");
    }

    @Test
    void whatIsNotAnIdOfTheDltPlatformIsRefused() {
        assertThat(owner.refused(PUT, PATH, new TextRegistrationText("AMAZOO!", "", Map.of()), "header"))
                .startsWith("A sender ID has 3 to 11 capital letters or digits");
        assertThat(owner.refused(PUT, PATH, new TextRegistrationText("AZ", "", Map.of()), "header"))
                .startsWith("A sender ID has 3 to 11 capital letters or digits");
        assertThat(owner.refused(PUT, PATH, new TextRegistrationText("", "12345", Map.of()), "entity"))
                .isEqualTo("The ID of the business on the DLT platform has only digits, most often 19. Please copy it"
                        + " again from the DLT platform.");
        assertThat(owner.refused(PUT, PATH, new TextRegistrationText("", "", Map.of("ORDER_SHIPPED", "1207-abc")),
                "ORDER_SHIPPED")).startsWith("A template ID on the DLT platform has only digits");
        assertThat(owner.refused(PUT, PATH, new TextRegistrationText("", "",
                Map.of("ORDER_PLACED", "1207100000000000001", "ORDER_SHIPPED", "1207 1000 0000 0000 001")),
                "ORDER_SHIPPED")).isEqualTo("This is the template ID of \"Order placed\" too: each text has its own."
                        + " Please copy it again from the DLT platform.");

        // everything may stay empty until the owner has it
        var empty = owner.put(PATH, new TextRegistrationText("", "", Map.of()));
        assertThat(empty.get("header").asString()).isEmpty();
        assertThat(Admin.each(empty.get("texts")).map(t -> t.get("state").asString())).containsOnly("NOT_REGISTERED");
    }

    @Test
    void onlyTheOwnerSeesTheTexts() {
        for (var role : new Role[] {Role.PACKING, Role.PRODUCTS, Role.ANSWERS}) {
            var other = owner.with(role);
            assertThat(other.send(GET, PATH, null)).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(other.send(PUT, PATH, new TextRegistrationText("AMAZOO", "", Map.of())))
                    .hasStatus(HttpStatus.FORBIDDEN);
        }
    }
}
