package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.alerts.PriceAlerts;
import app.shop.price.Prices;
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
 * "Tell me when the price comes down", as the shop website does it: a shopper who signed in says what they would pay
 * for a thing, in whole rupees, agrees to one message about it, word for word, and the message goes once, as soon as
 * the thing costs that or less and can be bought. Every test uses numbers of its own and puts back the prices and the
 * stock it changed: the wooden toy train costs ₹649, and 25 of each colour are left.
 */
@ShopTest
class PriceAlertTests {

    private static final String TRAIN = "wooden-toy-train";
    private static final BigDecimal PRICE = new BigDecimal("649.00");
    private static final int LEFT = 25;
    private static final Pattern CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\. It works for 10 minutes\\."
            + " Nobody from .+ will ever ask you for it\\.");
    private static final Pattern EMAIL_CODE =
            Pattern.compile("(\\d{6}) is your .+ code to confirm your email address\\..*", Pattern.DOTALL);
    private static final String SIGN_IN = "Please sign in first, so that we know where to send the text.";
    private static final String READ_AGAIN = "What we would send has changed. Please read it again.";
    private static final String WHOLE_RUPEES = "Please say a price in whole rupees, such as 499.";
    private static final String NOT_SOLD = "This is not sold any more.";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Prices prices;

    @Autowired
    Stock stock;

    @Autowired
    Settings settings;

    @Test
    void oneMessageGoesOnceWhenThePriceComesDown() {
        long red = variant("Red");
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);

        var offer = read(browser.offer(red, "599"));
        var words = "We will send one text to the number ending " + phone.substring(8)
                + " when Wooden toy train, Red, costs ₹599 or less, without delivery. Nothing else will be sent.";
        assertThat(offer.get("variant").asLong()).isEqualTo(red);
        assertThat(offer.get("atMost").asString()).isEqualTo("599.00");
        assertThat(offer.get("words").asString()).isEqualTo(words);

        var row = read(browser.want(red, "599", words)).get("rows").get(0);
        assertThat(row.get("variant").asLong()).isEqualTo(red);
        assertThat(row.get("slug").asString()).isEqualTo(TRAIN);
        assertThat(row.get("name").asString()).isEqualTo("Wooden toy train");
        assertThat(row.get("colour").asString()).isEqualTo("Red");
        assertThat(row.get("size").asString()).isEmpty();
        assertThat(row.get("atMost").asString()).isEqualTo("599.00");
        assertThat(row.get("now").asString()).isEqualTo("649.00");
        assertThat(row.get("onSale").asBoolean()).isTrue();
        assertThat(row.get("asked").asString()).isNotBlank();

        // asking again changes nothing
        var alerts = browser.alerts();
        assertThat(alerts.get("rows")).hasSize(1);
        assertThat(read(browser.want(red, "599", words))).isEqualTo(alerts);

        // the account keeps what the shopper agreed to, word for word, the number it goes to and the price then
        assertThat(jdbc.sql("""
                select a.phone || ' ' || a.at_most || ' ' || a.price_then || ' ' || a.wording
                from price_alert a join customer c on c.id = a.customer_id
                where c.phone = :phone
                """).param("phone", "+91" + phone).query(String.class).list())
                .containsExactly("+91" + phone + " 599.00 649.00 " + words);

        // someone else would pay less
        var other = phone();
        var second = new Browser();
        second.signIn(other);
        read(second.want(red, "549", second.words(red, "549")));

        try {
            prices.set(red, new BigDecimal("629.00"));
            assertThat(news(phone)).isEmpty();

            prices.set(red, new BigDecimal("599.00"));
            assertThat(news(phone)).containsExactly(down("Red", "Rs. 599"));
            assertThat(news(other)).isEmpty();
            assertThat(browser.alerts().get("rows")).isEmpty();
            assertThat(second.alerts().get("rows")).hasSize(1);

            prices.set(red, new BigDecimal("549.00"));
            assertThat(news(other)).containsExactly(down("Red", "Rs. 549"));
            assertThat(second.alerts().get("rows")).isEmpty();

            // the next prices send nothing more
            prices.set(red, PRICE);
            prices.set(red, new BigDecimal("399.00"));
            assertThat(news(phone)).hasSize(1);
            assertThat(news(other)).hasSize(1);
            assertThat(jdbc.sql("select count(*) from price_alert where phone = :phone and sent_at is not null")
                    .param("phone", "+91" + phone).query(Integer.class).single()).isEqualTo(1);
        } finally {
            prices.set(red, PRICE);
        }
    }

    @Test
    void theMessageWaitsWhileTheThingIsSoldOut() {
        long blue = variant("Blue");
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);
        read(browser.want(blue, "599", browser.words(blue, "599")));
        try {
            stock.set(blue, 0);
            prices.set(blue, new BigDecimal("579.00"));
            assertThat(news(phone)).isEmpty();
            assertThat(browser.alerts().get("rows")).singleElement()
                    .satisfies(row -> assertThat(row.get("now").asString()).isEqualTo("579.00"));

            // it goes as soon as the thing can be bought, with the price it has then
            stock.set(blue, 4);
            assertThat(news(phone)).containsExactly(down("Blue", "Rs. 579"));
            assertThat(browser.alerts().get("rows")).isEmpty();
        } finally {
            stock.set(blue, LEFT);
            prices.set(blue, PRICE);
        }
    }

    @Test
    void aStoppedOrChangedAlertStaysOnRecord() {
        long green = variant("Green");
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);
        read(browser.want(green, "599", browser.words(green, "599")));

        // another price stops the alert and starts a new one, with its own words
        assertThat(read(browser.want(green, "549", browser.words(green, "549"))).get("rows")).singleElement()
                .satisfies(row -> assertThat(row.get("atMost").asString()).isEqualTo("549.00"));

        assertThat(read(browser.stop(green)).get("rows")).isEmpty();
        // stopping again is fine
        assertThat(read(browser.stop(green)).get("rows")).isEmpty();
        try {
            prices.set(green, new BigDecimal("499.00"));
            assertThat(news(phone)).isEmpty();
        } finally {
            prices.set(green, PRICE);
        }
        // what was agreed, and when it was stopped, is kept
        assertThat(jdbc.sql("""
                select at_most from price_alert where phone = :phone and stopped_at is not null and sent_at is null
                order by id
                """).param("phone", "+91" + phone).query(String.class).list()).containsExactly("599.00", "549.00");

        // the shopper can ask again
        assertThat(read(browser.want(green, "599", browser.words(green, "599"))).get("rows")).hasSize(1);
        assertThat(read(browser.stop(green)).get("rows")).isEmpty();
    }

    @Test
    void aGuestSignsInFirstAndTheAlertsStayWithTheAccount() {
        long red = variant("Red");
        var browser = new Browser();
        assertThat(browser.alerts().get("rows")).isEmpty();
        refused(browser.offer(red, "599"), SIGN_IN);
        refused(browser.want(red, "599", "We will send one text."), SIGN_IN);
        refused(browser.stop(red), SIGN_IN);

        var phone = phone();
        browser.signIn(phone);
        assertThat(browser.alerts().get("rows")).isEmpty();
        read(browser.want(red, "599", browser.words(red, "599")));

        browser.signOut();
        assertThat(browser.alerts().get("rows")).isEmpty();
        refused(browser.offer(red, "599"), SIGN_IN);

        // another browser of the same account has it, and someone else does not
        var laptop = new Browser();
        laptop.signIn(phone);
        assertThat(laptop.alerts().get("rows")).singleElement()
                .satisfies(row -> assertThat(row.get("variant").asLong()).isEqualTo(red));
        var someoneElse = new Browser();
        someoneElse.signIn(phone());
        assertThat(someoneElse.alerts().get("rows")).isEmpty();
        assertThat(read(someoneElse.stop(red)).get("rows")).isEmpty();
        assertThat(laptop.alerts().get("rows")).hasSize(1);

        // the copy of the account's data has it, with the words that were agreed to
        assertThat(read(laptop.send(mvc.get().uri("/api/shop/account/data"))).get("priceAlerts")).singleElement()
                .satisfies(kept -> {
                    assertThat(kept.get("name").asString()).isEqualTo("Wooden toy train");
                    assertThat(kept.get("colour").asString()).isEqualTo("Red");
                    assertThat(new BigDecimal(kept.get("atMost").asString())).isEqualByComparingTo("599");
                    assertThat(kept.get("wording").asString()).startsWith("We will send one text to the number ending");
                    assertThat(kept.hasNonNull("stopped")).isFalse();
                });

        assertThat(read(laptop.stop(red)).get("rows")).isEmpty();
    }

    @Test
    void onlyALowerPriceInWholeRupeesAndOnlyWithTheWordsThatWereShown() {
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);
        long red = variant("Red");

        refused(browser.offer(red, null), WHOLE_RUPEES);
        for (var price : List.of("599.50", "0", "-1")) {
            refused(browser.offer(red, price), WHOLE_RUPEES);
            refused(browser.want(red, price, "We will send one text."), WHOLE_RUPEES);
        }
        refused(browser.offer(red, "649"), "It costs ₹649 now. Please say a lower price.");
        refused(browser.offer(red, "700"), "It costs ₹649 now. Please say a lower price.");
        refused(browser.offer(999_999_999L, "599"), NOT_SOLD);
        refused(browser.want(999_999_999L, "599", "We will send one text."), NOT_SOLD);

        // the words name the thing, the price and only the end of the number
        var words = browser.words(red, "599");
        assertThat(words).contains("ending " + phone.substring(8) + " ", "Wooden toy train, Red,", "₹599 or less")
                .doesNotContain(phone.substring(0, 8));
        assertThat(read(browser.offer(red, "599.00")).get("words").asString()).isEqualTo(words);
        refused(browser.want(red, "599", words.replace("one text", "texts")), READ_AGAIN);
        refused(browser.want(red, "599", words + " "), READ_AGAIN);
        refused(browser.want(red, "599", null), READ_AGAIN);
        // the words of one price do not do for another
        refused(browser.want(red, "549", words), READ_AGAIN);
        var wanted = "A change says whether the alert is wanted.";
        refused(browser.put(red, json.writeValueAsString(Map.of("atMost", 599, "words", words))), wanted);
        refused(browser.put(red, "{}"), wanted);

        // whatever is not JSON is turned away unread
        var body = json.writeValueAsString(Map.of("wanted", true, "atMost", 599, "words", words));
        for (var type : Arrays.asList(MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_FORM_URLENCODED_VALUE, null)) {
            var request = mvc.put().uri("/api/shop/price-alerts/" + red).content(body);
            var answer = browser.send(type == null ? request : request.contentType(type));
            assertThat(answer).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(browser.alerts().get("rows")).isEmpty();
        assertThat(news(phone)).isEmpty();
    }

    @Test
    void anEmailGoesTooWhenTheAccountHasAnAddress() {
        long red = variant("Red");
        var phone = phone();
        var email = "shopper" + ThreadLocalRandom.current().nextInt(1_000_000_000) + "@example.com";
        var browser = new Browser();
        browser.signIn(phone);
        browser.addEmail(email);

        var words = browser.words(red, "599");
        assertThat(words).isEqualTo("We will send one text to the number ending " + phone.substring(8)
                + ", and one email to the address on your account, when Wooden toy train, Red, costs ₹599 or less,"
                + " without delivery. Nothing else will be sent.");
        read(browser.want(red, "599", words));
        try {
            prices.set(red, new BigDecimal("589.00"));
            assertThat(news(phone)).containsExactly(down("Red", "Rs. 589"));
            assertThat(mails(email)).filteredOn(mail -> mail.get("subject").asString().startsWith("Price down"))
                    .singleElement().satisfies(mail -> {
                        assertThat(mail.get("subject").asString()).isEqualTo("Price down: Wooden toy train, Red");
                        assertThat(mail.get("body").asString()).startsWith(down("Red", "₹589"));
                    });
        } finally {
            prices.set(red, PRICE);
        }
    }

    @Test
    void anAccountHasAtMostFiftyPriceAlertsWaiting() {
        var phone = phone();
        var browser = new Browser();
        browser.signIn(phone);
        long red = variant("Red");
        var words = browser.words(red, "599");
        jdbc.sql("""
                insert into price_alert (customer_id, variant_id, phone, at_most, price_then, wording)
                select c.id, v.id, c.phone, 1, 2, 'Fifty others.'
                from customer c cross join (select id from product_variant where id <> :red order by id limit :most) v
                where c.phone = :phone
                """).param("red", red).param("most", PriceAlerts.MOST).param("phone", "+91" + phone).update();
        try {
            var waiting = browser.alerts().get("rows");
            assertThat(waiting).hasSize(PriceAlerts.MOST);
            refused(browser.want(red, "599", words),
                    PriceAlerts.MOST + " price alerts are waiting, the most there can be.");

            // stopping one makes room
            read(browser.stop(waiting.get(0).get("variant").asLong()));
            var rows = read(browser.want(red, "599", words)).get("rows");
            assertThat(rows).hasSize(PriceAlerts.MOST);
            assertThat(rows.get(0).get("variant").asLong()).isEqualTo(red);
        } finally {
            jdbc.sql("delete from price_alert where phone = :phone").param("phone", "+91" + phone).update();
        }
    }

    /** The message about a colour of the toy train, as a phone gets it ("Rs. 599") or an email ("₹599"). */
    private String down(String colour, String amount) {
        return "Good news from " + settings.shopName() + ": Wooden toy train, " + colour + ", costs " + amount
                + " now, without delivery. This is the one message you asked for.";
    }

    /**
     * A browser of its own: it sends the cookies it was given, keeps those it gets, and drops those it is told to
     * forget.
     */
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

        /** Adds an email address to the account, with the code that comes to it. */
        void addEmail(String email) {
            read(post("/api/shop/email/code", Map.of("email", email)));
            var code = mails(email).stream().map(mail -> EMAIL_CODE.matcher(mail.get("body").asString()))
                    .filter(Matcher::matches).findFirst().map(m -> m.group(1))
                    .orElseThrow(() -> new AssertionError("No code came to " + email + "."));
            read(post("/api/shop/email", Map.of("email", email, "code", code)));
        }

        JsonNode alerts() {
            return read(send(mvc.get().uri("/api/shop/price-alerts")));
        }

        MvcTestResult offer(long variant, @Nullable String atMost) {
            var request = mvc.get().uri("/api/shop/price-alerts/" + variant);
            return send(atMost == null ? request : request.param("atMost", atMost));
        }

        /** The words the shopper is shown before agreeing. */
        String words(long variant, String atMost) {
            return read(offer(variant, atMost)).get("words").asString();
        }

        MvcTestResult want(long variant, String atMost, @Nullable String words) {
            var change = new LinkedHashMap<String, Object>();
            change.put("wanted", true);
            change.put("atMost", new BigDecimal(atMost));
            if (words != null) {
                change.put("words", words);
            }
            return put(variant, json.writeValueAsString(change));
        }

        MvcTestResult stop(long variant) {
            return put(variant, json.writeValueAsString(Map.of("wanted", false)));
        }

        MvcTestResult put(long variant, String body) {
            return send(mvc.put().uri("/api/shop/price-alerts/" + variant).contentType(MediaType.APPLICATION_JSON)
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

    /** The emails that came to an address, newest first. */
    private List<JsonNode> mails(String email) {
        return read(mvc.get().uri("/api/shop/test-mailbox").param("email", email).exchange()).get("mails")
                .valueStream().toList();
    }

    /** A number of its own for each test: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** The toy train in a colour. */
    private long variant(String colour) {
        for (var choice : read(mvc.get().uri("/api/shop/products/" + TRAIN).exchange()).get("choices")) {
            if (choice.get("colour").asString().equals(colour)) {
                return choice.get("id").asLong();
            }
        }
        throw new AssertionError("There is no " + colour + " toy train.");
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
