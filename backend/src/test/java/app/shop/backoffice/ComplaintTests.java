package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.staff.Role;
import app.shop.stock.Stock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Complaints. A signed-in shopper makes one without writing to anyone, about one of their orders or none, and a text
 * confirms it at once with its number. Who answers shoppers sees the open ones with the nearest deadline first: a first
 * answer within 48 hours, and a resolution within a month. Each answer and the close are texted; the shopper reads
 * them on the website, where the shop speaks as one.
 */
@ShopTest
class ComplaintTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");
    private static final String SHOP = "/api/shop/complaints";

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

    @Test
    void aShopperComplainsAndTheShopAnswersAndClosesItWithATextAtEachStep() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var shopper = new Browser();
            shopper.signIn(phone);
            var order = shopper.buy(mug, 1, phone);

            var made = shopper.read(shopper.post(SHOP, Map.of("about", "DELIVERY", "order", order,
                    "words", "  The parcel did not come.  \r\n\r\n\r\n\r\n It says delivered. ")));
            var number = made.get("number").asString();
            assertThat(number).matches("C-[1-9][0-9]{5}");
            assertThat(made.get("about").asString()).isEqualTo("DELIVERY");
            assertThat(made.get("order").asString()).isEqualTo(order);
            assertThat(made.get("state").asString()).isEqualTo("NEW");
            var madeAt = instant(made, "madeAt");
            assertThat(Duration.between(madeAt, instant(made, "answerBy"))).isEqualTo(Duration.ofHours(48));
            assertThat(instant(made, "resolveBy").atZone(INDIA).toLocalDate())
                    .isEqualTo(madeAt.atZone(INDIA).toLocalDate().plusMonths(1));
            assertThat(made.get("messages")).hasSize(1);
            var first = made.get("messages").get(0);
            assertThat(first.get("fromShop").asBoolean()).isFalse();
            assertThat(first.get("body").asString()).isEqualTo("The parcel did not come.\n\nIt says delivered.");
            assertThat(first.has("by")).isFalse();
            assertThat(texts(phone).getFirst()).endsWith(": we have your complaint " + number + ". A person answers you"
                    + " within 48 hours, and we resolve it by " + DAY.format(instant(made, "resolveBy").atZone(INDIA))
                    + ". You find it, with what you wrote, in Help and contact.");

            var row = shopper.read(shopper.get(SHOP)).get("rows").get(0);
            assertThat(row.get("number").asString()).isEqualTo(number);
            assertThat(row.get("state").asString()).isEqualTo("NEW");
            assertThat(row.get("first").asString()).startsWith("The parcel did not come.");

            // who answers finds it by the complaint, the order or the phone, with its first deadline
            var owner = Admin.owner(mvc, json, jdbc);
            var answerer = owner.with(Role.ANSWERS);
            var typed = phone.substring(0, 5) + "-" + phone.substring(5);
            for (var q : List.of(number, number.substring(2), order, typed)) {
                var lines = answerer.get("/complaints?q=" + q).get("lines");
                assertThat(lines).as(q).hasSize(1);
                var line = lines.get(0);
                assertThat(line.get("number").asString()).isEqualTo(number);
                assertThat(line.get("order").asString()).isEqualTo(order);
                assertThat(line.get("phone").asString()).isEqualTo("+91 " + phone.substring(0, 5) + " "
                        + phone.substring(5));
                assertThat(line.get("waiting").asBoolean()).isTrue();
                assertThat(line.get("late").asBoolean()).isFalse();
                assertThat(line.get("due").asString()).isEqualTo(made.get("answerBy").asString());
            }
            var path = "/complaints/" + number;
            var file = answerer.get(path);
            assertThat(file.get("order").get("number").asString()).isEqualTo(order);
            assertThat(file.get("order").get("status").asString()).isEqualTo("CONFIRMED");
            assertThat(file.get("texts").get(0).get("purpose").asString()).isEqualTo("complaint");

            // an answer is texted, and its deadline is now the resolution
            var answered = answerer.post(path + "/answer", Map.of("words", "We are asking the courier. "));
            assertThat(answered.get("state").asString()).isEqualTo("ANSWERED");
            assertThat(answered.get("waiting").asBoolean()).isFalse();
            assertThat(answered.get("due").asString()).isEqualTo(made.get("resolveBy").asString());
            var answer = answered.get("notes").get(1);
            assertThat(answer.get("fromShop").asBoolean()).isTrue();
            assertThat(answer.get("by").asString()).isEqualTo(name(answerer.account()));
            assertThat(texts(phone).getFirst()).endsWith(": we answered your complaint " + number + ". You find our"
                    + " answer in Help and contact, under Your complaints.");

            // the shopper reads it without the name of who wrote it, and adds to it
            var seen = shopper.read(shopper.get(SHOP + "/" + number.substring(2)));
            assertThat(seen.get("state").asString()).isEqualTo("ANSWERED");
            assertThat(seen.get("messages").get(1).get("body").asString()).isEqualTo("We are asking the courier.");
            assertThat(seen.get("messages").get(1).has("by")).isFalse();
            int sent = texts(phone).size();
            var added = shopper.read(shopper.post(SHOP + "/" + number + "/messages", Map.of("words", "Thank you.")));
            assertThat(added.get("messages")).hasSize(3);
            assertThat(texts(phone)).hasSize(sent);
            assertThat(answerer.get("/complaints?q=" + number).get("lines").get(0).get("waiting").asBoolean()).isTrue();

            // closed once, with what was done, also when pressed twice
            var closed = answerer.post(path + "/close", Map.of("words", "The courier found it, and it came today."));
            assertThat(closed.get("state").asString()).isEqualTo("CLOSED");
            assertThat(closed.get("closedBy").asString()).isEqualTo(name(answerer.account()));
            assertThat(closed.hasNonNull("due")).isFalse();
            assertThat(texts(phone).getFirst()).endsWith(": your complaint " + number + " is resolved. What we did is"
                    + " in Help and contact, under Your complaints. Thank you for telling us.");
            sent = texts(phone).size();
            assertThat(answerer.post(path + "/close", Map.of("words", "Again.")).get("notes")).hasSize(4);
            assertThat(texts(phone)).hasSize(sent);
            assertThat(answerer.get("/complaints?q=" + number).get("lines")).isEmpty();
            assertThat(answerer.get("/complaints?closed=true&q=" + number).get("lines")).hasSize(1);

            // a closed complaint takes no more words
            assertThat(shopper.refused(SHOP + "/" + number + "/messages", Map.of("words", "One more thing."), "words"))
                    .isEqualTo("This complaint is closed. When something is still wrong, please make a new one.");
            assertThat(answerer.refused(HttpMethod.POST, path + "/answer", Map.of("words", "Hello"), "words"))
                    .isEqualTo("This complaint is closed already.");

            // the log says who answered and who closed it; what was written stays with the complaint
            var id = jdbc.sql("select id from complaint where number = :n")
                    .param("n", Integer.parseInt(number.substring(2))).query(Long.class).single();
            assertThat(jdbc.sql("select sentence from audit_log where subject = 'complaint' and subject_id = :id order"
                    + " by id").param("id", id).query(String.class).list())
                    .containsExactly("Answered complaint " + number + ".", "Closed complaint " + number + ".");
        });
    }

    @Test
    void aShopperSignsInAndComplainsOnlyAboutTheirOwnOrders() {
        var guest = new Browser();
        assertThat(guest.read(guest.get(SHOP)).get("rows")).isEmpty();
        assertThat(guest.refused(SHOP, Map.of("about", "OTHER", "words", "Hello"), "phone"))
                .isEqualTo("Please sign in first: your complaints are kept with your mobile number.");

        var shopper = new Browser();
        shopper.signIn(phone());
        // another website cannot make one in the shopper's name: a form or plain text is turned away unread
        for (var type : List.of(MediaType.APPLICATION_FORM_URLENCODED, MediaType.TEXT_PLAIN)) {
            assertThat(shopper.send(mvc.post().uri(SHOP).contentType(type).content("about=OTHER&words=Hello")))
                    .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        assertThat(shopper.refused(SHOP, Map.of("words", "Hello"), "about"))
                .isEqualTo("Please choose what it is about.");
        assertThat(shopper.refused(SHOP, Map.of("about", "WEATHER", "words", "Hello"), "about"))
                .isEqualTo("Please choose what it is about.");
        assertThat(shopper.refused(SHOP, Map.of("about", "OTHER", "words", " \n "), "words"))
                .isEqualTo("Please write what happened.");
        assertThat(shopper.refused(SHOP, Map.of("about", "OTHER", "words", "a".repeat(2001)), "words"))
                .isEqualTo("Please keep this under 2,000 letters: it has 2,001.");
        for (var order : List.of("12", "123-456-789")) {
            assertThat(shopper.refused(SHOP, Map.of("about", "PRODUCT", "order", order, "words", "Broken"), "order"))
                    .isEqualTo("Please choose one of your orders, or none.");
        }

        // nobody else reads it, or adds to it
        var mine = shopper.read(shopper.post(SHOP, Map.of("about", "OTHER", "order", "", "words", "Hello")));
        assertThat(mine.hasNonNull("order")).isFalse();
        var number = mine.get("number").asString();
        var other = new Browser();
        other.signIn(phone());
        assertThat(other.get(SHOP + "/" + number)).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(other.post(SHOP + "/" + number + "/messages", Map.of("words", "Mine now")))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(guest.refused(SHOP + "/" + number + "/messages", Map.of("words", "Hello"), "phone")).isNotEmpty();
        assertThat(other.get(SHOP + "/C-12")).hasStatus(HttpStatus.NOT_FOUND);

        // five a day is enough for any trouble
        for (int made = 1; made < 5; made++) {
            assertThat(shopper.post(SHOP, Map.of("about", "OTHER", "words", "Hello " + made))).hasStatusOk();
        }
        assertThat(shopper.refused(SHOP, Map.of("about", "OTHER", "words", "Hello again"), "words"))
                .isEqualTo("You made 5 complaints today. Please add what is new to one of them, or call us.");
        assertThat(shopper.read(shopper.get(SHOP)).get("rows")).hasSize(5);
    }

    @Test
    void theNearestDeadlineComesFirstAndALateOneIsMarked() {
        var shopper = new Browser();
        shopper.signIn(phone());
        var fresh = shopper.read(shopper.post(SHOP, Map.of("about", "MONEY", "words", "Where is my refund?")))
                .get("number").asString();
        var old = shopper.read(shopper.post(SHOP, Map.of("about", "RETURN", "words", "Nobody came to collect it.")))
                .get("number").asString();
        jdbc.sql("""
                update complaint set made_at = made_at - interval '3 days', answer_by = answer_by - interval '3 days',
                                     resolve_by = resolve_by - interval '3 days'
                where number = :n
                """).param("n", Integer.parseInt(old.substring(2))).update();

        var answerer = Admin.owner(mvc, json, jdbc).with(Role.ANSWERS);
        var list = answerer.get("/complaints");
        assertThat(list.get("late").asInt()).isPositive();
        assertThat(list.get("open").asInt()).isGreaterThanOrEqualTo(2);
        var numbers = Admin.each(list.get("lines")).map(l -> l.get("number").asString()).toList();
        assertThat(numbers).contains(old, fresh);
        assertThat(numbers.indexOf(old)).isLessThan(numbers.indexOf(fresh));
        var late = Admin.each(list.get("lines")).filter(l -> l.get("number").asString().equals(old)).findFirst()
                .orElseThrow();
        assertThat(late.get("late").asBoolean()).isTrue();
        assertThat(answerer.get("/complaints/" + old).get("late").asBoolean()).isTrue();
        assertThat(answerer.get("/complaints/" + fresh).get("late").asBoolean()).isFalse();

        // others may not read complaints; owners may
        assertThat(answerer.nobody().send(HttpMethod.GET, "/complaints", null)).hasStatus(HttpStatus.UNAUTHORIZED);
        var packer = Admin.owner(mvc, json, jdbc).with(Role.PACKING, Role.MONEY);
        assertThat(packer.send(HttpMethod.GET, "/complaints/" + old, null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(Admin.owner(mvc, json, jdbc).get("/complaints/" + old).get("number").asString()).isEqualTo(old);
        assertThat(answerer.send(HttpMethod.GET, "/complaints/C-999999", null)).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void theTextsOfAPhoneShowWithTheirCodesHidden() {
        var phone = phone();
        var shopper = new Browser();
        shopper.signIn(phone);
        var code = code(phone);

        var answerer = Admin.owner(mvc, json, jdbc).with(Role.ANSWERS);
        var typed = "0" + phone.substring(0, 5) + "-" + phone.substring(5);
        var sent = answerer.get("/complaints/texts?phone=" + typed);
        assertThat(sent.get("phone").asString()).isEqualTo("+91 " + phone.substring(0, 5) + " " + phone.substring(5));
        var text = sent.get("texts").get(0);
        assertThat(text.get("purpose").asString()).isEqualTo("sign-in");
        assertThat(text.get("body").asString()).startsWith("•••••• is your ").doesNotContain(code);
        assertThat(answerer.refused(HttpMethod.GET, "/complaints/texts?phone=12345", null, "phone"))
                .isEqualTo("Type a 10-digit mobile number, such as 98765 43210.");
    }

    private Instant instant(JsonNode node, String field) {
        return Instant.parse(node.get(field).asString());
    }

    private String name(long account) {
        return jdbc.sql("select name from staff where id = :id").param("id", account).query(String.class).single();
    }

    /** The texts that came to a phone, newest first. */
    private List<String> texts(String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        assertThat(answer).hasStatusOk();
        return read(answer).get("texts").valueStream().map(t -> t.get("body").asString()).toList();
    }

    private String code(String phone) {
        return texts(phone).stream().map(SIGN_IN_CODE::matcher).filter(Matcher::matches).findFirst()
                .map(m -> m.group(1)).orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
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

        /** Asks for a code, reads it from the test inbox and signs in with it. */
        void signIn(String phone) {
            read(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", code(phone))));
        }

        String buy(long variant, int quantity, String phone) {
            read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
            var cart = read(get("/api/shop/cart"));
            var form = new LinkedHashMap<String, Object>(ADDRESS);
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

        MvcTestResult get(String path) {
            return send(mvc.get().uri(path));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)));
        }

        /** The message of a field that the server refused, after making sure it was refused. */
        String refused(String path, Map<String, ?> body, String field) {
            var answer = post(path, body);
            assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            var problem = ComplaintTests.this.read(answer);
            var message = problem.path("fields").path(field);
            assertThat(message.isMissingNode()).as("a message for %s in %s", field, problem).isFalse();
            return message.asString();
        }

        JsonNode read(MvcTestResult answer) {
            assertThat(answer).hasStatusOk();
            return ComplaintTests.this.read(answer);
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
