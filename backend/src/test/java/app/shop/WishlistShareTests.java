package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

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
 * Sharing a wishlist: a shopper who signed in makes a link, and anybody with it sees the things on the list at today's
 * prices, but never who made it. Every test is a shopper of their own, with a number of their own.
 */
@ShopTest
class WishlistShareTests {

    private static final String SHARING = "/api/shop/wishlist-share";
    private static final String LISTS = "/api/shop/lists/";
    private static final String MUG = "chai-mug-320-ml";
    private static final String KURTA = "cotton-kurta";
    private static final String SHOES = "everyday-shoes";
    private static final String GONE = "This list is not shared any more.";
    private static final Pattern CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\. It works for 10 minutes\\."
            + " Nobody from .+ will ever ask you for it\\.");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Test
    void aLinkShowsTheListToAnybodyButNotWhoMadeIt() {
        var phone = phone();
        var shopper = new Browser();
        // a guest shares nothing: a list is shared from an account
        assertThat(read(shopper.sharing()).get("shared").asBoolean()).isFalse();
        refused(shopper.share("Gifts"), "Please sign in first: a list is shared from an account.");

        shopper.signIn(phone);
        shopper.wish(SHOES, "Black");
        shopper.wish(KURTA, "Yellow");
        shopper.wish(MUG, "Pink");
        var none = read(shopper.sharing());
        assertThat(none.get("shared").asBoolean()).isFalse();
        assertThat(none.hasNonNull("token")).isFalse();

        var sharing = read(shopper.share("  Diwali \t gifts  "));
        assertThat(sharing.get("shared").asBoolean()).isTrue();
        assertThat(sharing.get("title").asString()).isEqualTo("Diwali gifts");
        assertThat(sharing.hasNonNull("since")).isTrue();
        var token = sharing.get("token").asString();
        assertThat(token).matches("[A-Za-z0-9_-]{22}");
        assertThat(read(shopper.sharing())).isEqualTo(sharing);

        // somebody else, who is not signed in, sees the things, newest first, at today's prices
        var stranger = new Browser();
        var answer = stranger.list(token);
        var list = read(answer);
        assertThat(list.get("title").asString()).isEqualTo("Diwali gifts");
        assertThat(list.get("count").asInt()).isEqualTo(3);
        var rows = list.get("rows");
        assertThat(rows.valueStream().map(row -> row.get("slug").asString())).containsExactly(MUG, KURTA, SHOES);
        var own = read(shopper.send(mvc.get().uri("/api/shop/wishlist"))).get("rows");
        for (int i = 0; i < 3; i++) {
            for (var field : List.of("slug", "name", "colour", "size", "picture", "variant", "price", "left", "stand")) {
                assertThat(rows.get(i).get(field)).as(field).isEqualTo(own.get(i).get(field));
            }
            // neither when it was saved nor what it cost then
            assertThat(rows.get(i).has("saved")).isFalse();
            assertThat(rows.get(i).has("was")).isFalse();
        }
        assertThat(rows.get(0).hasNonNull("variant")).isTrue();
        assertThat(rows.get(1).hasNonNull("variant")).as("the size is to be chosen").isFalse();
        assertThat(rows.get(2).get("stand").asString()).isEqualTo("SOLD_OUT");
        var body = new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat(body).doesNotContain(phone, owner(phone).toString());

        // a new name keeps the link
        var renamed = read(shopper.share("Birthday"));
        assertThat(renamed.get("token").asString()).isEqualTo(token);
        assertThat(read(stranger.list(token)).get("title").asString()).isEqualTo("Birthday");
        assertThat(read(shopper.share(null)).get("title").asString()).isEmpty();

        // the link belongs to the account, not to the browser
        shopper.signOut();
        assertThat(read(shopper.sharing()).get("shared").asBoolean()).isFalse();
        assertThat(read(stranger.list(token)).get("count").asInt()).isEqualTo(3);
        var phoneToo = new Browser();
        phoneToo.signIn(phone);
        assertThat(read(phoneToo.sharing()).get("token").asString()).isEqualTo(token);
        // and is in the file of what the shop keeps
        var data = read(phoneToo.send(mvc.get().uri("/api/shop/account/data")));
        assertThat(data.get("wishlistSharing").get("token").asString()).isEqualTo(token);

        // stopped, the link shows nothing any more, also once the list is shared again
        var stopped = read(phoneToo.stop());
        assertThat(stopped.get("shared").asBoolean()).isFalse();
        assertThat(stopped.hasNonNull("token")).isFalse();
        gone(stranger.list(token));
        var again = read(phoneToo.share("")).get("token").asString();
        assertThat(again).isNotEqualTo(token);
        gone(stranger.list(token));
        assertThat(read(stranger.list(again)).get("count").asInt()).isEqualTo(3);
    }

    @Test
    void whatIsNotSoldAnyMoreIsLeftOut() {
        var phone = phone();
        var shopper = new Browser();
        shopper.signIn(phone);
        shopper.wish(MUG, "Blue");
        // a colour of the shoes that is not sold any more, as if it had been taken out of the shop since
        jdbc.sql("""
                insert into wish (owner, product_id, colour, size, price)
                select :o, id, 'Gold', '', 499 from product where slug = :s
                """).param("o", owner(phone)).param("s", SHOES).update();
        var own = read(shopper.send(mvc.get().uri("/api/shop/wishlist"))).get("rows");
        assertThat(own.valueStream().map(row -> row.get("stand").asString())).containsExactlyInAnyOrder("OK", "STOPPED");

        var list = read(new Browser().list(read(shopper.share("")).get("token").asString()));
        assertThat(list.get("count").asInt()).isOne();
        assertThat(list.get("rows")).singleElement().satisfies(row -> {
            assertThat(row.get("slug").asString()).isEqualTo(MUG);
            assertThat(row.get("colour").asString()).isEqualTo("Blue");
        });
    }

    @Test
    void theNameOfAListHasNoAddressNorPhoneNumber() {
        var shopper = new Browser();
        shopper.signIn(phone());
        refused(shopper.share("x".repeat(41)), "A name has at most 40 letters.");
        var address = "Please leave web and email addresses out of the name: everybody with the link sees it.";
        for (var name : List.of("www.example.com", "See https://shop.example", "me@example.com", "Gifts.in")) {
            refused(shopper.share(name), address);
        }
        var number = "Please leave phone numbers out of the name: everybody with the link sees it.";
        for (var name : List.of("Call 9800000012", "Call 98000 00012", "+91 98000-00012", "Ring ९८०००००००१२")) {
            refused(shopper.share(name), number);
        }
        assertThat(read(shopper.sharing()).get("shared").asBoolean()).isFalse();

        // a year, a date or a size is fine
        for (var name : List.of("Diwali 2026", "Wedding 12-12-2026", "Size 10 shoes", "x".repeat(40))) {
            assertThat(read(shopper.share(name)).get("title").asString()).isEqualTo(name);
        }
        // the unseen characters that turn text around are taken out
        assertThat(read(shopper.share("Gifts‮ for Asha")).get("title").asString()).isEqualTo("Gifts for Asha");

        refused(shopper.put("{}"), "A change says whether the list is shared.");
        refused(shopper.put("{\"title\":\"Gifts\"}"), "A change says whether the list is shared.");
        // whatever is not JSON is turned away unread
        for (var type : Arrays.asList(MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_FORM_URLENCODED_VALUE, null)) {
            var request = mvc.put().uri(SHARING).content("{\"shared\":false}");
            var answer = shopper.send(type == null ? request : request.contentType(type));
            assertThat(answer).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(read(shopper.sharing()).get("shared").asBoolean()).isTrue();
    }

    @Test
    void aLinkThatWasNeverMadeShowsNothing() {
        var stranger = new Browser();
        gone(stranger.list("AAAAAAAAAAAAAAAAAAAAAA"));
        gone(stranger.list("short"));
        gone(stranger.list("A".repeat(23)));
        gone(stranger.list("AAAAAAAAAAAAAAAAAAAAA."));
    }

    @Test
    void deletingTheAccountEndsTheLink() {
        var phone = phone();
        var shopper = new Browser();
        shopper.signIn(phone);
        shopper.wish(MUG, "Pink");
        var token = read(shopper.share("Gifts")).get("token").asString();
        var stranger = new Browser();
        assertThat(read(stranger.list(token)).get("count").asInt()).isOne();

        read(shopper.post("/api/shop/account/delete/code", Map.of()));
        read(shopper.post("/api/shop/account/delete", Map.of("code", code(phone))));
        gone(stranger.list(token));
        assertThat(jdbc.sql("select count(*) from wishlist_share where token = :t").param("t", token).query(Long.class)
                .single()).isZero();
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

        /** Saves a product in a colour, without choosing a size. */
        void wish(String slug, String colour) {
            var change = Map.of("colour", colour, "size", "", "saved", true, "key", UUID.randomUUID().toString());
            read(send(mvc.put().uri("/api/shop/wishlist/" + slug).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(change))));
        }

        MvcTestResult sharing() {
            return send(mvc.get().uri(SHARING));
        }

        MvcTestResult share(@Nullable String title) {
            var change = new LinkedHashMap<String, Object>();
            change.put("shared", true);
            if (title != null) {
                change.put("title", title);
            }
            return put(json.writeValueAsString(change));
        }

        MvcTestResult stop() {
            return put("{\"shared\":false}");
        }

        MvcTestResult put(String body) {
            return send(mvc.put().uri(SHARING).contentType(MediaType.APPLICATION_JSON).content(body));
        }

        MvcTestResult list(String token) {
            return send(mvc.get().uri(LISTS + token));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }
    }

    /** The newest sign-in code in the test inbox of a phone. */
    private String code(String phone) {
        var texts = read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts");
        return texts.valueStream().map(text -> CODE.matcher(text.get("body").asString())).filter(Matcher::matches)
                .findFirst().map(m -> m.group(1)).orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** Whose cart and wishlist the account of a phone has. */
    private UUID owner(String phone) {
        return jdbc.sql("select owner from customer where phone = :p").param("p", "+91" + phone).query(UUID.class)
                .single();
    }

    /** A number of its own for each test: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static void refused(MvcTestResult answer, String message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(message);
    }

    private static void gone(MvcTestResult answer) {
        assertThat(answer).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).contains(GONE);
    }
}
