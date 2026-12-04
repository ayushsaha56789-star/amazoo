package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.alerts.Alerts;
import app.shop.settings.Settings;
import app.shop.stock.Stock;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Tell me when it is back", as the shop website does it: a shopper who signed in agrees to one text about a thing that
 * is sold out, word for word, and the text goes once, as soon as the thing can be bought again. Every test uses
 * numbers of its own and puts back the stock it changed; until phase 5 the texts are read from the test inbox.
 */
@ShopTest
class AlertTests {

    private static final String SHOES = "everyday-shoes";
    private static final String KURTA = "cotton-kurta";
    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\. It works for 10 minutes\\."
            + " Nobody from .+ will ever ask you for it\\.");
    private static final String SIGN_IN = "Please sign in first, so that we know where to send the text.";
    private static final String READ_AGAIN = "What we would send has changed. Please read it again.";
    private static final String CAN_BE_BOUGHT = "Good news: this can be bought now.";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    @Autowired
    Settings settings;

    @Test
    void oneTextGoesOnceWhenTheThingIsBack() {
        long six = variant(SHOES, "Green", "6");
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);

        var offer = read(browser.offer(six));
        var words = "We will send one text to the number ending " + phone.substring(8)
                + " when Everyday shoes, Green, size 6, can be bought again. Nothing else will be sent.";
        assertThat(offer.get("variant").asLong()).isEqualTo(six);
        assertThat(offer.get("words").asString()).isEqualTo(words);
        assertThat(offer.get("waiting").asBoolean()).isFalse();

        var row = read(browser.want(six, words)).get("rows").get(0);
        assertThat(row.get("variant").asLong()).isEqualTo(six);
        assertThat(row.get("slug").asString()).isEqualTo(SHOES);
        assertThat(row.get("name").asString()).isEqualTo("Everyday shoes");
        assertThat(row.get("colour").asString()).isEqualTo("Green");
        assertThat(row.get("size").asString()).isEqualTo("6");
        assertThat(row.get("onSale").asBoolean()).isTrue();
        assertThat(row.get("asked").asString()).isNotBlank();
        assertThat(read(browser.offer(six)).get("waiting").asBoolean()).isTrue();

        // asking again changes nothing
        var alerts = browser.alerts();
        assertThat(alerts.get("rows")).hasSize(1);
        assertThat(read(browser.want(six, words))).isEqualTo(alerts);

        // the account keeps what the shopper agreed to, word for word, and the number the text goes to
        assertThat(jdbc.sql("""
                select a.phone || ' ' || a.wording from alert_request a join customer c on c.id = a.customer_id
                where c.phone = :phone
                """).param("phone", "+91" + phone).query(String.class).list())
                .containsExactly("+91" + phone + " " + words);

        // someone else waits for the same thing
        var other = phone();
        var second = new Browser();
        second.signIn(other);
        read(second.want(six, second.words(six)));

        var back = "Good news from " + settings.shopName()
                + ": Everyday shoes, Green, size 6, can be bought again. This is the one message you asked for.";
        try {
            stock.set(six, 3);
            assertThat(news(phone)).containsExactly(back);
            assertThat(news(other)).containsExactly(back);
            assertThat(browser.alerts().get("rows")).isEmpty();
            assertThat(second.alerts().get("rows")).isEmpty();
            refused(browser.offer(six), CAN_BE_BOUGHT);

            // the next changes of the stock send nothing more
            stock.set(six, 0);
            stock.set(six, 2);
            assertThat(news(phone)).hasSize(1);
            assertThat(news(other)).hasSize(1);
            assertThat(jdbc.sql("select count(*) from alert_request where phone = :phone and sent_at is not null")
                    .param("phone", "+91" + phone).query(Integer.class).single()).isEqualTo(1);
        } finally {
            stock.set(six, 0);
        }
    }

    @Test
    void aStoppedAlertSendsNothingAndStaysOnRecord() {
        long six = variant(SHOES, "Pink", "6");
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);
        read(browser.want(six, browser.words(six)));

        assertThat(read(browser.stop(six)).get("rows")).isEmpty();
        // stopping again is fine
        assertThat(read(browser.stop(six)).get("rows")).isEmpty();
        assertThat(read(browser.offer(six)).get("waiting").asBoolean()).isFalse();
        try {
            stock.set(six, 3);
            assertThat(news(phone)).isEmpty();
        } finally {
            stock.set(six, 0);
        }
        // what was agreed, and when it was stopped, is kept
        assertThat(jdbc.sql("""
                select count(*) from alert_request where phone = :phone and stopped_at is not null and sent_at is null
                """).param("phone", "+91" + phone).query(Integer.class).single()).isEqualTo(1);

        // the shopper can ask again
        assertThat(read(browser.want(six, browser.words(six))).get("rows")).hasSize(1);
        assertThat(read(browser.stop(six)).get("rows")).isEmpty();
    }

    @Test
    void aGuestSignsInFirstAndTheAlertsStayWithTheAccount() {
        long xl = variant(KURTA, "Red", "XL");
        var browser = new Browser();
        assertThat(browser.alerts().get("rows")).isEmpty();
        refused(browser.offer(xl), SIGN_IN);
        refused(browser.want(xl, "We will send one text."), SIGN_IN);
        refused(browser.stop(xl), SIGN_IN);

        var phone = phone();
        browser.signIn(phone);
        assertThat(browser.alerts().get("rows")).isEmpty();
        read(browser.want(xl, browser.words(xl)));

        browser.signOut();
        assertThat(browser.alerts().get("rows")).isEmpty();
        refused(browser.offer(xl), SIGN_IN);

        // another browser of the same account has it, and someone else does not
        var laptop = new Browser();
        laptop.signIn(phone);
        assertThat(laptop.alerts().get("rows")).singleElement()
                .satisfies(row -> assertThat(row.get("variant").asLong()).isEqualTo(xl));
        var someoneElse = new Browser();
        someoneElse.signIn(phone());
        assertThat(someoneElse.alerts().get("rows")).isEmpty();
        assertThat(read(someoneElse.stop(xl)).get("rows")).isEmpty();
        assertThat(laptop.alerts().get("rows")).hasSize(1);

        assertThat(read(laptop.stop(xl)).get("rows")).isEmpty();
    }

    @Test
    void onlyAThingThatIsSoldOutAndOnlyWithTheWordsThatWereShown() {
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);

        long mug = variant(MUG, "Blue", null);
        refused(browser.offer(mug), CAN_BE_BOUGHT);
        refused(browser.want(mug, "We will send one text."), CAN_BE_BOUGHT);
        refused(browser.offer(999_999_999L), "This is not sold any more.");
        refused(browser.want(999_999_999L, "We will send one text."), "This is not sold any more.");

        // the words name the thing and only the end of the number
        long xl = variant(KURTA, "White", "XL");
        var words = browser.words(xl);
        assertThat(words).contains("ending " + phone.substring(8) + " ", "Cotton kurta, White, size XL,")
                .doesNotContain(phone.substring(0, 8));
        refused(browser.want(xl, words.replace("one text", "texts")), READ_AGAIN);
        refused(browser.want(xl, words + " "), READ_AGAIN);
        refused(browser.want(xl, null), READ_AGAIN);
        var wanted = "A change says whether the alert is wanted.";
        refused(browser.put(xl, json.writeValueAsString(Map.of("words", words))), wanted);
        refused(browser.put(xl, "{}"), wanted);

        // whatever is not JSON is turned away unread
        var body = json.writeValueAsString(Map.of("wanted", true, "words", words));
        for (var type : Arrays.asList(MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_FORM_URLENCODED_VALUE, null)) {
            var request = mvc.put().uri("/api/shop/alerts/" + xl).content(body);
            var answer = browser.send(type == null ? request : request.contentType(type));
            assertThat(answer).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(browser.alerts().get("rows")).isEmpty();
        assertThat(news(phone)).isEmpty();
    }

    @Test
    void anAccountHasAtMostFiftyAlertsWaiting() {
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);
        long xl = variant(KURTA, "Blue", "XL");
        var words = browser.words(xl);
        jdbc.sql("""
                insert into alert_request (customer_id, variant_id, phone, wording)
                select c.id, v.id, c.phone, 'Fifty others.'
                from customer c cross join (select id from product_variant where id <> :xl order by id limit :most) v
                where c.phone = :phone
                """).param("xl", xl).param("most", Alerts.MOST).param("phone", "+91" + phone).update();
        try {
            var waiting = browser.alerts().get("rows");
            assertThat(waiting).hasSize(Alerts.MOST);
            refused(browser.want(xl, words), Alerts.MOST + " alerts are waiting, the most there can be.");

            // stopping one makes room
            read(browser.stop(waiting.get(0).get("variant").asLong()));
            var rows = read(browser.want(xl, words)).get("rows");
            assertThat(rows).hasSize(Alerts.MOST);
            assertThat(rows.get(0).get("variant").asLong()).isEqualTo(xl);
        } finally {
            jdbc.sql("delete from alert_request where phone = :phone").param("phone", "+91" + phone).update();
        }
    }

    /** A browser of its own: it sends the cookies it was given, keeps those it gets, and drops those it is told to forget. */
    private final class Browser {

        private final Map<String, Cookie> cookies = new LinkedHashMap<>();

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : cookies.values()) {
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

        /** Asks for a code, reads it from the test inbox and signs in with it. */
        void signIn(String phone) {
            read(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", code(phone))));
        }

        void signOut() {
            read(post("/api/shop/sign-out", Map.of("everywhere", false)));
        }

        JsonNode alerts() {
            return read(send(mvc.get().uri("/api/shop/alerts")));
        }

        MvcTestResult offer(long variant) {
            return send(mvc.get().uri("/api/shop/alerts/" + variant));
        }

        /** The words the shopper is shown before agreeing. */
        String words(long variant) {
            return read(offer(variant)).get("words").asString();
        }

        MvcTestResult want(long variant, @Nullable String words) {
            var change = new LinkedHashMap<String, Object>();
            change.put("wanted", true);
            if (words != null) {
                change.put("words", words);
            }
            return put(variant, json.writeValueAsString(change));
        }

        MvcTestResult stop(long variant) {
            return put(variant, json.writeValueAsString(Map.of("wanted", false)));
        }

        MvcTestResult put(long variant, String body) {
            return send(mvc.put().uri("/api/shop/alerts/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(body));
        }

        private MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }

    /** The newest sign-in code in the test inbox of a phone. */
    private String code(String phone) {
        return inbox(phone).stream().map(CODE::matcher).filter(Matcher::matches).findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** The texts of a phone that are not sign-in codes, newest first. */
    private List<String> news(String phone) {
        return inbox(phone).stream().filter(body -> !CODE.matcher(body).matches()).toList();
    }

    private List<String> inbox(String phone) {
        var texts = read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts");
        return texts.valueStream().map(text -> text.get("body").asString()).toList();
    }

    /** A number of its own for each test: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** The kind of a product in a colour and a size. */
    private long variant(String slug, String colour, @Nullable String size) {
        for (var choice : read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices")) {
            if (choice.get("colour").asString().equals(colour)
                    && (size == null || choice.get("size").asString().equals(size))) {
                return choice.get("id").asLong();
            }
        }
        throw new AssertionError("There is no " + colour + " " + size + " " + slug + ".");
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static void refused(MvcTestResult answer, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(message);
    }
}
