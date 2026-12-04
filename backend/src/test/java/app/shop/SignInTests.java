package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import jakarta.servlet.http.Cookie;

import app.shop.customer.Customers;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signing in with a code sent to the phone, as the shop website does it: the code and its limits, and what a guest had
 * joining the account. Every test uses numbers of its own; until phase 5 the texts are read from the test inbox.
 */
@ShopTest
class SignInTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final String UMBRELLA = "wide-umbrella-one-hand-open";
    private static final String KURTA = "cotton-kurta";
    private static final Pattern CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\. It works for 10 minutes\\."
            + " Nobody from .+ will ever ask you for it\\.");
    private static final String NOT_RIGHT = "That code is not right. ";
    private static final String DEAD = "This code does not work any more. Please ask for a new one.";
    private static final String WAIT = "You can ask for a new code in ";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aCodeFromTheTestInboxSignsIn() {
        var phone = phone();
        var browser = new Browser();
        var guest = browser.me();
        assertThat(guest.hasNonNull("phone")).isFalse();
        assertThat(guest.get("notice").asString()).isEqualTo(Customers.NOTICE);
        assertThat(guest.get("testInbox").asBoolean()).isTrue();

        var sent = read(browser.ask(phone));
        assertThat(sent.get("phone").asString()).isEqualTo(shown(phone));
        assertThat(sent.get("again").asInt()).isEqualTo(30);
        assertThat(inbox(phone)).singleElement().satisfies(text -> {
            assertThat(text.get("body").asString()).matches(CODE);
            assertThat(text.get("at").asString()).isNotBlank();
        });
        assertThat(browser.cookies).isEmpty();

        var answer = browser.signIn(phone, code(phone));
        var welcome = read(answer);
        assertThat(welcome.get("phone").asString()).isEqualTo(shown(phone));
        assertThat(welcome.get("kept").asInt()).isZero();
        assertThat(answer.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).anySatisfy(cookie -> assertThat(cookie)
                .startsWith("shopper=").contains("Path=/", "Max-Age=34560000", "HttpOnly", "SameSite=Lax"));
        assertThat(browser.cookies).containsOnlyKeys("shopper");
        assertThat(browser.me().get("phone").asString()).isEqualTo(shown(phone));

        // the account keeps what the shopper was told, word for word, once
        signIn(browser, phone);
        assertThat(jdbc.sql("""
                select c.wording from consent c join customer u on u.id = c.customer_id where u.phone = :phone
                """).param("phone", "+91" + phone).query(String.class).list()).containsExactly(Customers.NOTICE);
    }

    @Test
    void aNumberIsTheSameAccountHoweverItIsTyped() {
        var phone = phone();
        var browser = new Browser();
        read(browser.ask("+91 " + phone.substring(0, 5) + " " + phone.substring(5)));
        // the same number, typed in other ways, waits for the same code
        for (var typed : List.of(phone, "0" + phone, "91" + phone, "0091-" + phone, "(+91) " + phone, devanagari(phone))) {
            refused(browser.ask(typed), WAIT);
        }
        // a code can be typed with a space, or in the digits of another script
        var code = code(phone);
        read(browser.signIn(devanagari(phone), code.substring(0, 3) + " " + devanagari(code.substring(3))));
        assertThat(browser.me().get("phone").asString()).isEqualTo(shown(phone));

        var notMobile = "Type a 10-digit mobile number, such as 98765 43210.";
        for (var typed : List.of("12345", "5876543210", "98765432100", "98765 4321O", "phone")) {
            refused(browser.ask(typed), notMobile);
        }
        refused(browser.send(mvc.post().uri("/api/shop/sign-in/code").contentType(MediaType.APPLICATION_JSON)
                .content("{}")), notMobile);
        refused(browser.signIn("12345", "123456"), notMobile);
    }

    @Test
    void wrongCodesCountDownAndThenTheCodeStopsWorking() {
        var phone = phone();
        var browser = new Browser();
        read(browser.ask(phone));
        var right = code(phone);
        var wrong = "%06d".formatted((Integer.parseInt(right) + 1) % 1_000_000);
        refused(browser.signIn(phone, "12345"), "The code has 6 digits.");
        refused(browser.signIn(phone, "12a456"), "The code has 6 digits.");
        refused(browser.signIn(phone, wrong), NOT_RIGHT + "4 tries left.");
        refused(browser.signIn(phone, wrong), NOT_RIGHT + "3 tries left.");
        refused(browser.signIn(phone, wrong), NOT_RIGHT + "2 tries left.");
        refused(browser.signIn(phone, wrong), NOT_RIGHT + "1 try left.");
        refused(browser.signIn(phone, wrong), NOT_RIGHT + "Please ask for a new code.");
        refused(browser.signIn(phone, right), DEAD);
        assertThat(browser.me().hasNonNull("phone")).isFalse();
        assertThat(browser.cookies).isEmpty();
    }

    @Test
    void aCodeWorksOnceAndForTenMinutes() {
        var phone = phone();
        read(new Browser().ask(phone));
        var code = code(phone);
        read(new Browser().signIn(phone, code));
        refused(new Browser().signIn(phone, code), DEAD);

        // a phone that signed in can have a new code at once
        var browser = new Browser();
        assertThat(read(browser.ask(phone)).get("again").asInt()).isEqualTo(30);
        jdbc.sql("update phone_code set until = now() - interval '1 second' where phone = :phone")
                .param("phone", "+91" + phone).update();
        refused(browser.signIn(phone, code(phone)), DEAD);
    }

    @Test
    void eachNewCodeWaitsLongerAndAPhoneGetsEightADay() {
        var phone = phone();
        var browser = new Browser();
        int[] waits = {30, 60, 120, 300, 600, 1800, 3600};
        for (int wait : waits) {
            assertThat(read(browser.ask(phone)).get("again").asInt()).isEqualTo(wait);
            refused(browser.ask(phone), WAIT);
            earlier(phone, wait);
        }
        // the eighth: the next one waits until a day after the first
        int day = 86_400 - IntStream.of(waits).sum();
        assertThat(read(browser.ask(phone)).get("again").asInt()).isBetween(day - 5, day);
        refused(browser.ask(phone), WAIT + "23 hours.");
        assertThat(inbox(phone)).hasSize(8);

        // every code that was sent still works, but signing in does not make the day any shorter
        read(browser.signIn(phone, code(phone)));
        refused(browser.ask(phone), WAIT + "23 hours.");
    }

    @Test
    void signingInStartsTheWaitsAgain() {
        var phone = phone();
        var browser = new Browser();
        assertThat(read(browser.ask(phone)).get("again").asInt()).isEqualTo(30);
        refused(browser.ask(phone), WAIT);
        read(browser.signIn(phone, code(phone)));
        assertThat(read(browser.ask(phone)).get("again").asInt()).isEqualTo(30);
    }

    // The tests of the limits of the hour start without the codes of the other tests, and what they do is undone.

    @Test
    @Transactional
    void oneNetworkGetsFiftyCodesAnHour() {
        noCodesYet();
        var office = new Browser("203.0.113.7");
        for (int i = 0; i < 50; i++) {
            read(office.ask(phone()));
        }
        var phone = phone();
        refused(office.ask(phone), "Many codes were asked for from your network. Please try again in an hour.");
        assertThat(inbox(phone)).isEmpty();
        // another network is not held up, and neither is the laptop that runs the shop
        read(new Browser("198.51.100.20").ask(phone()));
        read(new Browser().ask(phone()));
    }

    @Test
    @Transactional
    void aBrowserCannotSayItIsTheLaptop() {
        // where a request came from is said by the server in front of the shop, never by the browser
        noCodesYet();
        var office = new Browser("192.0.2.44");
        office.says.put("Forwarded", "for=127.0.0.1");
        office.says.put("X-Forwarded-For", "127.0.0.1");
        for (int i = 0; i < 50; i++) {
            read(office.ask(phone()));
        }
        var phone = phone();
        refused(office.ask(phone), "Many codes were asked for from your network. Please try again in an hour.");
        assertThat(inbox(phone)).isEmpty();
    }

    @Test
    @Transactional
    void theWholeShopSendsAtMostFiveHundredCodesAnHour() {
        noCodesYet();
        jdbc.sql("""
                insert into phone_code (phone, hash, asker, until)
                select '+910000000000', 'flood', 'flood', now() + interval '10 minutes' from generate_series(1, 500)
                """).update();
        var phone = phone();
        refused(new Browser("198.51.100.30").ask(phone), "Codes cannot be sent right now. Please try again in a few"
                + " minutes.");
        assertThat(inbox(phone)).isEmpty();
        jdbc.sql("delete from phone_code where asker = 'flood'").update();
        read(new Browser("198.51.100.30").ask(phone));
    }

    @Test
    void whatAGuestHadJoinsTheAccountWithNothingLostOrDoubled() {
        var phone = phone();
        long mug = variant(MUG, null, null);
        long umbrella = variant(UMBRELLA, null, null);
        long kurta = variant(KURTA, "Yellow", "M");

        // a guest fills a cart and a wishlist, then signs in for the first time
        var first = new Browser();
        read(first.cart(mug, 2, UUID.randomUUID()));
        read(first.cart(umbrella, 1, UUID.randomUUID()));
        read(first.save(KURTA, "Yellow", ""));
        read(first.save(MUG, "Pink", ""));
        var pinkSaved = row(first.wishlist(), MUG).get("saved").asString();
        var answer = first.signIn(phone, ask(first, phone));
        assertThat(read(answer).get("kept").asInt()).isEqualTo(4);
        assertThat(answer.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
                .anySatisfy(cookie -> assertThat(cookie).startsWith("guest=;").contains("Max-Age=0"));
        assertThat(first.cookies).containsOnlyKeys("shopper");
        assertThat(quantities(first.cart())).containsExactlyInAnyOrderEntriesOf(Map.of(mug, 2, umbrella, 1));
        assertThat(first.wishlist().get("count").asInt()).isEqualTo(2);

        // another browser, a guest too, has some of the same things
        var second = new Browser();
        var sentTwice = UUID.randomUUID();
        read(second.cart(mug, 3, sentTwice));
        read(second.cart(kurta, 1, UUID.randomUUID()));
        read(second.save(KURTA, "Yellow", "M"));
        read(second.save(MUG, "Pink", ""));
        var guest = second.cookies.get("guest");
        assertThat(read(second.signIn(phone, ask(second, phone))).get("kept").asInt()).isEqualTo(4);

        // the larger number of a thing, each thing once, and a size that was chosen
        var cart = second.cart();
        assertThat(quantities(cart)).containsExactlyInAnyOrderEntriesOf(Map.of(mug, 3, umbrella, 1, kurta, 1));
        var wishlist = second.wishlist();
        assertThat(wishlist.get("count").asInt()).isEqualTo(2);
        assertThat(row(wishlist, KURTA).get("size").asString()).isEqualTo("M");
        assertThat(row(wishlist, MUG).get("saved").asString()).isEqualTo(pinkSaved);
        assertThat(first.cart()).isEqualTo(cart);
        assertThat(first.wishlist()).isEqualTo(wishlist);

        // a change the browser sends again after signing in still counts once
        var again = read(second.cart(mug, 5, sentTwice));
        assertThat(again.get("version").asInt()).isEqualTo(cart.get("version").asInt());
        assertThat(quantities(again)).containsEntry(mug, 3);

        // the guest is gone: its old cookie has nothing
        var old = new Browser();
        old.cookies.put("guest", guest);
        assertThat(old.cart().get("lines")).isEmpty();
        assertThat(old.wishlist().get("rows")).isEmpty();
    }

    @Test
    void signingOutLeavesANewGuestAndSigningInBringsTheCartBack() {
        var phone = phone();
        long mug = variant(MUG, null, null);
        var browser = new Browser();
        signIn(browser, phone);
        read(browser.cart(mug, 2, UUID.randomUUID()));
        var token = browser.cookies.get("shopper");

        var answer = browser.signOut(false);
        assertThat(read(answer).hasNonNull("phone")).isFalse();
        assertThat(answer.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).anySatisfy(
                cookie -> assertThat(cookie).startsWith("shopper=;").contains("Max-Age=0", "HttpOnly", "SameSite=Lax"));
        assertThat(browser.cookies).isEmpty();
        assertThat(browser.cart().get("lines")).isEmpty();

        // the cookie it had does not work any more, wherever it is sent from
        var copy = new Browser();
        copy.cookies.put("shopper", token);
        assertThat(copy.me().hasNonNull("phone")).isFalse();
        assertThat(copy.cart().get("lines")).isEmpty();

        assertThat(signIn(browser, phone).get("kept").asInt()).isZero();
        assertThat(quantities(browser.cart())).containsExactlyEntriesOf(Map.of(mug, 2));
    }

    @Test
    void signingOutEverywhereEndsEveryBrowserOfTheAccount() {
        var phone = phone();
        var mobile = new Browser();
        signIn(mobile, phone);
        var laptop = new Browser();
        signIn(laptop, phone);
        var someoneElse = new Browser();
        signIn(someoneElse, phone());

        read(laptop.signOut(true));
        assertThat(mobile.me().hasNonNull("phone")).isFalse();
        assertThat(laptop.me().hasNonNull("phone")).isFalse();
        assertThat(someoneElse.me().hasNonNull("phone")).isTrue();
    }

    @Test
    void aSessionLastsNinetyDaysFromItsLastUse() {
        var phone = phone();
        var browser = new Browser();
        signIn(browser, phone);
        jdbc.sql("""
                update customer_session set seen_at = now() - interval '2 days', until = now() + interval '1 hour'
                where customer_id = (select id from customer where phone = :phone)
                """).param("phone", "+91" + phone).update();
        assertThat(browser.me().hasNonNull("phone")).isTrue();
        assertThat(jdbc.sql("""
                select bool_and(until > now() + interval '89 days') from customer_session
                where customer_id = (select id from customer where phone = :phone)
                """).param("phone", "+91" + phone).query(Boolean.class).single()).isTrue();

        jdbc.sql("""
                update customer_session set until = now() - interval '1 second'
                where customer_id = (select id from customer where phone = :phone)
                """).param("phone", "+91" + phone).update();
        assertThat(browser.me().hasNonNull("phone")).isFalse();
    }

    @Test
    void aCookieThatIsNoSessionLeavesTheBrowserAGuest() {
        long mug = variant(MUG, null, null);
        var browser = new Browser();
        read(browser.cart(mug, 1, UUID.randomUUID()));
        for (var token : List.of("A".repeat(43), "not-a-token", "")) {
            browser.cookies.put("shopper", new Cookie("shopper", token));
            assertThat(browser.me().hasNonNull("phone")).isFalse();
            assertThat(quantities(browser.cart())).containsExactlyEntriesOf(Map.of(mug, 1));
        }
        // a change goes to the guest's cart too
        read(browser.cart(mug, 2, UUID.randomUUID()));
        assertThat(quantities(browser.cart())).containsExactlyEntriesOf(Map.of(mug, 2));
    }

    /**
     * Another website can make a browser send a form, or plain text, but not JSON: that would ask the shop first, and
     * the shop says no. So whatever is not JSON is turned away unread, and changes nothing.
     */
    @Test
    void onlyJsonIsReadSoAnotherWebsiteCannotChangeAnything() {
        var phone = phone();
        long mug = variant(MUG, null, null);
        var browser = new Browser();
        signIn(browser, phone);
        read(browser.cart(mug, 1, UUID.randomUUID()));
        var cart = browser.cart();
        var wishlist = browser.wishlist();
        var stranger = phone();
        var key = UUID.randomUUID();
        var bodies = Map.of(
                "/api/shop/sign-in/code", "{\"phone\":\"" + stranger + "\"}",
                "/api/shop/sign-in", "{\"phone\":\"" + stranger + "\",\"code\":\"123456\"}",
                "/api/shop/sign-out", "{\"everywhere\":true}",
                "/api/shop/cart/" + mug + "/to-wishlist", "{\"key\":\"" + key + "\"}",
                "/api/shop/wishlist/" + MUG + "/to-cart", "{\"colour\":\"Pink\",\"key\":\"" + key + "\"}");
        var guest = new Browser();
        for (var type : new String[] {MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_FORM_URLENCODED_VALUE,
                MediaType.MULTIPART_FORM_DATA_VALUE, null}) {
            for (var shopper : List.of(browser, guest)) {
                bodies.forEach((path, body) -> unsupported(shopper.send(typed(mvc.post().uri(path), type, body))));
                unsupported(shopper.send(typed(mvc.put().uri("/api/shop/cart/" + mug), type,
                        "{\"quantity\":9,\"key\":\"" + key + "\"}")));
                unsupported(shopper.send(typed(mvc.put().uri("/api/shop/wishlist/" + MUG), type,
                        "{\"colour\":\"Pink\",\"size\":\"\",\"saved\":true,\"key\":\"" + key + "\"}")));
            }
        }
        assertThat(browser.me().get("phone").asString()).isEqualTo(shown(phone));
        assertThat(browser.cart()).isEqualTo(cart);
        assertThat(browser.wishlist()).isEqualTo(wishlist);
        assertThat(inbox(phone)).hasSize(1);
        assertThat(inbox(stranger)).isEmpty();
        assertThat(guest.cookies).isEmpty();
    }

    /**
     * A browser of its own: it sends the cookies it was given, keeps those it gets, and drops those it is told to
     * forget. "address" is the network it asks from, and "says" the headers it adds to each request.
     */
    private final class Browser {

        private final Map<String, Cookie> cookies = new LinkedHashMap<>();
        private final Map<String, String> says = new LinkedHashMap<>();
        private final String address;

        Browser() {
            this("127.0.0.1");
        }

        Browser(String address) {
            this.address = address;
        }

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : cookies.values()) {
                request = request.cookie(cookie);
            }
            for (var said : says.entrySet()) {
                request = request.header(said.getKey(), said.getValue());
            }
            var answer = request.with(r -> {
                r.setRemoteAddr(address);
                return r;
            }).exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                if (cookie.getMaxAge() == 0) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie);
                }
            }
            return answer;
        }

        JsonNode me() {
            return read(send(mvc.get().uri("/api/shop/me")));
        }

        MvcTestResult ask(String phone) {
            return post("/api/shop/sign-in/code", Map.of("phone", phone));
        }

        MvcTestResult signIn(String phone, String code) {
            return post("/api/shop/sign-in", Map.of("phone", phone, "code", code));
        }

        MvcTestResult signOut(boolean everywhere) {
            return post("/api/shop/sign-out", Map.of("everywhere", everywhere));
        }

        MvcTestResult cart(long variant, int quantity, UUID key) {
            return send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", key))));
        }

        MvcTestResult save(String slug, String colour, String size) {
            return send(mvc.put().uri("/api/shop/wishlist/" + slug).contentType(MediaType.APPLICATION_JSON).content(
                    json.writeValueAsString(Map.of("colour", colour, "size", size, "saved", true, "key", UUID.randomUUID()))));
        }

        JsonNode cart() {
            return read(send(mvc.get().uri("/api/shop/cart")));
        }

        JsonNode wishlist() {
            return read(send(mvc.get().uri("/api/shop/wishlist")));
        }

        private MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }

    /** Asks for a code and signs in with it. */
    private JsonNode signIn(Browser browser, String phone) {
        return read(browser.signIn(phone, ask(browser, phone)));
    }

    /** Asks for a code, and reads it from the test inbox. */
    private String ask(Browser browser, String phone) {
        read(browser.ask(phone));
        return code(phone);
    }

    /** The newest code in the test inbox of a phone. */
    private String code(String phone) {
        var matcher = CODE.matcher(inbox(phone).get(0).get("body").asString());
        assertThat(matcher.matches()).isTrue();
        return matcher.group(1);
    }

    private List<JsonNode> inbox(String phone) {
        var texts = read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts");
        return texts.valueStream().toList();
    }

    private void noCodesYet() {
        jdbc.sql("delete from phone_code").update();
    }

    /** Moves the codes of a phone back in time, as if "seconds" had gone by. */
    private void earlier(String phone, int seconds) {
        jdbc.sql("update phone_code set sent_at = sent_at - make_interval(secs => :s) where phone = :phone")
                .param("s", seconds).param("phone", "+91" + phone).update();
    }

    /** A number of its own for each test: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private static String shown(String phone) {
        return "+91 " + phone.substring(0, 5) + " " + phone.substring(5);
    }

    /** The same digits as Hindi writes them. */
    private static String devanagari(String digits) {
        var written = new StringBuilder();
        digits.chars().forEach(c -> written.append(Character.isDigit(c) ? (char) ('०' + c - '0') : (char) c));
        return written.toString();
    }

    private static MockMvcTester.MockMvcRequestBuilder typed(MockMvcTester.MockMvcRequestBuilder request,
            @Nullable String type, String body) {
        var withBody = request.content(body);
        return type == null ? withBody : withBody.contentType(type);
    }

    private static Map<Long, Integer> quantities(JsonNode cart) {
        var quantities = new LinkedHashMap<Long, Integer>();
        cart.get("lines").forEach(line -> quantities.put(line.get("variant").asLong(), line.get("quantity").asInt()));
        return quantities;
    }

    private static JsonNode row(JsonNode wishlist, String slug) {
        return wishlist.get("rows").valueStream().filter(r -> r.get("slug").asString().equals(slug)).findFirst()
                .orElseThrow(() -> new AssertionError("No " + slug + " in the wishlist."));
    }

    /** The first kind of a product, or of a colour and a size. */
    private long variant(String slug, @Nullable String colour, @Nullable String size) {
        for (var choice : read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices")) {
            if ((colour == null || choice.get("colour").asString().equals(colour))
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

    private static void unsupported(MvcTestResult answer) {
        assertThat(answer).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        assertThat(answer.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }
}
