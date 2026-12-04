package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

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
import app.shop.customer.Customers;
import app.shop.orders.Orders;
import app.shop.settings.Settings;
import app.shop.staff.Role;
import app.shop.stock.Stock;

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
 * An email address on the account: it is added with a code sent to it, and from then on what the shop texts a shopper
 * goes there too, a complaint with a copy of what was written. The codes that sign in or confirm an order only ever go
 * to the phone. Until phase 5 the emails are read from the test mailbox.
 */
@ShopTest
class EmailTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*");
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Pattern EMAIL_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your email address\\."
            + " It works for 10 minutes\\. Nobody from .+ will ever ask you for it\\.\n\nThe address is added to your"
            + " account only with this code\\. If you did not ask for it, nothing happens\\.");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");
    private static final String WHY = "You get this email because you added this address to your account with us. To"
            + " stop these emails, remove the address on your account page.";
    private static final String NOT_RIGHT = "That code is not right. ";
    private static final String DEAD = "This code does not work any more. Please ask for a new one.";
    private static final String SIGN_IN_FIRST = "Please sign in first";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    @Autowired
    Stock stock;

    @Autowired
    Orders orders;

    @Test
    void anAddressIsKeptOnlyWithTheCodeSentToIt() {
        var phone = phone();
        var email = email();
        var shopper = new Browser();
        assertThat(shopper.refused("/api/shop/email/code", Map.of("email", email), "phone")).startsWith(SIGN_IN_FIRST);
        shopper.signIn(phone);
        var me = shopper.read(shopper.get("/api/shop/me"));
        assertThat(me.has("email")).isFalse();
        assertThat(me.get("emailNotice").asString()).isEqualTo(Customers.EMAIL_NOTICE);

        var typed = "  " + email.toUpperCase(Locale.ROOT) + " ";
        var sent = shopper.read(shopper.post("/api/shop/email/code", Map.of("email", typed)));
        assertThat(sent.get("email").asString()).isEqualTo(email);
        assertThat(sent.get("again").asInt()).isEqualTo(30);
        assertThat(mails(email)).singleElement().satisfies(mail -> {
            assertThat(mail.get("subject").asString()).isEqualTo("Your " + settings.shopName() + " code");
            assertThat(mail.get("body").asString()).matches(EMAIL_CODE);
        });
        // the code went to the address, not to the phone
        assertThat(texts(phone)).hasSize(1);

        var code = emailCode(email);
        var wrong = "%06d".formatted((Integer.parseInt(code) + 1) % 1_000_000);
        assertThat(shopper.refused("/api/shop/email", Map.of("email", email, "code", wrong), "code"))
                .isEqualTo(NOT_RIGHT + "4 tries left.");
        assertThat(shopper.read(shopper.get("/api/shop/me")).has("email")).isFalse();

        var kept = shopper.read(shopper.post("/api/shop/email", Map.of("email", typed, "code", code)));
        assertThat(kept.get("email").asString()).isEqualTo(email);
        assertThat(shopper.read(shopper.get("/api/shop/me")).get("email").asString()).isEqualTo(email);
        assertThat(jdbc.sql("""
                select c.wording from consent c join customer a on a.id = c.customer_id
                where a.phone = :phone and c.purpose = 'email'
                """).param("phone", "+91" + phone).query(String.class).list()).containsExactly(Customers.EMAIL_NOTICE);
        // a code works once, and only for the account it was sent for
        assertThat(shopper.refused("/api/shop/email", Map.of("email", email, "code", code), "code")).isEqualTo(DEAD);
        var other = new Browser();
        other.signIn(phone());
        assertThat(other.refused("/api/shop/email", Map.of("email", email, "code", code), "code")).isEqualTo(DEAD);
        assertThat(other.read(other.get("/api/shop/me")).has("email")).isFalse();
    }

    @Test
    void aCodeConfirmsOnlyTheAddressItWentToAndNeverSignsIn() {
        var phone = phone();
        var shopper = new Browser();
        shopper.signIn(phone);
        var mine = email();
        shopper.read(shopper.post("/api/shop/email/code", Map.of("email", mine)));
        var code = emailCode(mine);
        assertThat(shopper.refused("/api/shop/email", Map.of("email", email(), "code", code), "code"))
                .isEqualTo(NOT_RIGHT + "4 tries left.");

        // the code of an email is no sign-in code, even while a sign-in code waits
        var stranger = new Browser();
        stranger.read(stranger.post("/api/shop/sign-in/code", Map.of("phone", phone)));
        assertThat(stranger.refused("/api/shop/sign-in", Map.of("phone", phone, "code", code), "code"))
                .startsWith(NOT_RIGHT);
        assertThat(stranger.read(stranger.get("/api/shop/me")).has("phone")).isFalse();

        assertThat(shopper.read(shopper.post("/api/shop/email", Map.of("email", mine, "code", code)))
                .get("email").asString()).isEqualTo(mine);
    }

    @Test
    void whatCannotBeAnAddressIsRefused() {
        var shopper = new Browser();
        shopper.signIn(phone());
        for (var typed : List.of("", "   ")) {
            assertThat(shopper.refused("/api/shop/email/code", Map.of("email", typed), "email"))
                    .isEqualTo("Please type your email address.");
        }
        for (var typed : List.of("asha", "asha@example", "asha@@example.com", "asha rao@example.com",
                "asha@example..com", "@example.com", "asha@example.com.", "a".repeat(250) + "@example.com")) {
            assertThat(shopper.refused("/api/shop/email/code", Map.of("email", typed), "email")).as(typed)
                    .isEqualTo("Type an email address, such as name@example.com.");
        }
        // a form or plain text is turned away unread, so that no other website can change the address
        assertThat(shopper.send(mvc.post().uri("/api/shop/email/remove")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content("email=asha%40example.com")))
                .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void eachNewCodeWaitsLongerWithWaitsOfItsOwn() {
        var phone = phone();
        var shopper = new Browser();
        shopper.signIn(phone);
        assertThat(shopper.read(shopper.post("/api/shop/email/code", Map.of("email", email()))).get("again").asInt())
                .isEqualTo(30);
        // another address is no way around the wait
        assertThat(shopper.refused("/api/shop/email/code", Map.of("email", email()), "email"))
                .startsWith("You can ask for a new code in ");
        jdbc.sql("update phone_code set sent_at = sent_at - interval '30 seconds' where phone = :phone")
                .param("phone", "+91" + phone).update();
        assertThat(shopper.read(shopper.post("/api/shop/email/code", Map.of("email", email()))).get("again").asInt())
                .isEqualTo(60);
        // signing in waits for its own codes only
        assertThat(new Browser().read(new Browser().post("/api/shop/sign-in/code", Map.of("phone", phone)))
                .get("again").asInt()).isEqualTo(30);
    }

    @Test
    void whatTheShopTellsAShopperGoesByEmailTooButNoCodeDoes() {
        long mug = mug();
        keeping(mug, () -> {
            var phone = phone();
            var email = email();
            var shopper = new Browser();
            shopper.signIn(phone);
            shopper.addEmail(email);
            int before = mails(email).size();

            // a code that confirms an order goes to the phone only; the order then goes to both
            var guest = new Browser();
            var order = guest.buy(mug, 1, phone);
            var orderMail = mails(email).getFirst();
            assertThat(orderMail.get("subject").asString()).isEqualTo("Your order " + order);
            var placed = texts(phone).getFirst();
            assertThat(placed).contains("order " + order + " is placed.");
            // the same words, with ₹ where a text, without Unicode, says "Rs."
            assertThat(placed).contains("Please pay Rs. ");
            assertThat(orderMail.get("body").asString()).isEqualTo(placed.replace("Rs. ", "₹") + "\n\n" + WHY);
            assertThat(mails(email)).hasSize(before + 1);

            // a complaint: the text says where to read it, the email has a copy of it
            var made = shopper.read(shopper.post("/api/shop/complaints", Map.of("about", "PRODUCT",
                    "words", "The box was open.\n\nOne cup is missing.")));
            var number = made.get("number").asString();
            var complaintMail = mails(email).getFirst();
            assertThat(complaintMail.get("subject").asString()).isEqualTo("Your complaint " + number);
            var text = texts(phone).getFirst();
            assertThat(text).contains("we have your complaint " + number).doesNotContain("One cup");
            assertThat(complaintMail.get("body").asString()).isEqualTo(text
                    + "\n\nWhat you wrote:\nThe box was open.\n\nOne cup is missing.\n\n" + WHY);

            var answerer = Admin.owner(mvc, json, jdbc).with(Role.ANSWERS);
            answerer.post("/complaints/" + number + "/answer", Map.of("words", "We are sending a new cup."));
            assertThat(mails(email).getFirst().get("body").asString())
                    .contains("we answered your complaint " + number)
                    .contains("\n\nOur answer:\nWe are sending a new cup.\n\n" + WHY);

            // signing in again sends nothing by email
            int now = mails(email).size();
            new Browser().signIn(phone);
            assertThat(mails(email)).hasSize(now);
        });
    }

    @Test
    void removingTheAddressStopsTheEmails() {
        var phone = phone();
        var email = email();
        var shopper = new Browser();
        shopper.signIn(phone);
        shopper.addEmail(email);
        assertThat(new Browser().refused("/api/shop/email/remove", Map.of("email", email), "phone"))
                .startsWith(SIGN_IN_FIRST);

        // a page that is older than the address cannot remove it
        assertThat(shopper.read(shopper.post("/api/shop/email/remove", Map.of("email", email())))
                .get("email").asString()).isEqualTo(email);
        var gone = shopper.read(shopper.post("/api/shop/email/remove", Map.of("email", email)));
        assertThat(gone.has("email")).isFalse();
        assertThat(shopper.read(shopper.get("/api/shop/me")).has("email")).isFalse();
        // pressed twice, it is removed once
        assertThat(shopper.read(shopper.post("/api/shop/email/remove", Map.of("email", email))).has("email")).isFalse();

        int before = mails(email).size();
        shopper.read(shopper.post("/api/shop/complaints", Map.of("about", "OTHER", "words", "Just a question.")));
        assertThat(texts(phone).getFirst()).contains("we have your complaint");
        assertThat(mails(email)).hasSize(before);
    }

    @Test
    void theStaffSeeTheEmailsOfAShopperWithTheCodesHidden() {
        var phone = phone();
        var email = email();
        var shopper = new Browser();
        shopper.signIn(phone);
        var code = shopper.addEmail(email);
        var made = shopper.read(shopper.post("/api/shop/complaints", Map.of("about", "OTHER", "words", "Hello.")));

        var answerer = Admin.owner(mvc, json, jdbc).with(Role.ANSWERS);
        var sent = Admin.each(answerer.get("/complaints/texts?phone=" + phone).get("texts")).toList();
        assertThat(sent).hasSize(4);
        var mail = sent.get(0);
        assertThat(mail.get("purpose").asString()).isEqualTo("complaint");
        assertThat(mail.get("email").asString()).isEqualTo(email);
        assertThat(mail.get("body").asString()).contains("What you wrote:\nHello.");
        var text = sent.get(1);
        assertThat(text.get("purpose").asString()).isEqualTo("complaint");
        assertThat(text.has("email")).isFalse();
        var codeMail = sent.get(2);
        assertThat(codeMail.get("purpose").asString()).isEqualTo("email");
        assertThat(codeMail.get("email").asString()).isEqualTo(email);
        assertThat(codeMail.get("body").asString()).startsWith("•••••• is your ").doesNotContain(code);
        assertThat(sent.get(3).get("purpose").asString()).isEqualTo("sign-in");

        var file = answerer.get("/complaints/" + made.get("number").asString());
        assertThat(Admin.each(file.get("texts")).map(t -> t.path("email").asString(""))).contains(email, "");
    }

    /** The texts that came to a phone, newest first. */
    private List<String> texts(String phone) {
        var answer = mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange();
        assertThat(answer).hasStatusOk();
        return read(answer).get("texts").valueStream().map(t -> t.get("body").asString()).toList();
    }

    /** The emails that came to an address, newest first. */
    private List<JsonNode> mails(String email) {
        var answer = mvc.get().uri("/api/shop/test-mailbox").param("email", email).exchange();
        assertThat(answer).hasStatusOk();
        return read(answer).get("mails").valueStream().toList();
    }

    private String code(String phone, Pattern kind) {
        return texts(phone).stream().map(kind::matcher).filter(Matcher::matches).findFirst()
                .map(m -> m.group(1)).orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    private String emailCode(String email) {
        var matcher = EMAIL_CODE.matcher(mails(email).getFirst().get("body").asString());
        assertThat(matcher.matches()).isTrue();
        return matcher.group(1);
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
            read(post("/api/shop/sign-in", Map.of("phone", phone, "code", code(phone, SIGN_IN_CODE))));
        }

        /** Asks for a code for the address, reads it from the test mailbox and confirms the address with it. */
        String addEmail(String email) {
            read(post("/api/shop/email/code", Map.of("email", email)));
            var code = emailCode(email);
            read(post("/api/shop/email", Map.of("email", email, "code", code)));
            return code;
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
                read(post("/api/shop/orders/" + number + "/confirm", Map.of("code", code(phone, ORDER_CODE))));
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
            var problem = EmailTests.this.read(answer);
            var message = problem.path("fields").path(field);
            assertThat(message.isMissingNode()).as("a message for %s in %s", field, problem).isFalse();
            return message.asString();
        }

        JsonNode read(MvcTestResult answer) {
            assertThat(answer).hasStatusOk();
            return EmailTests.this.read(answer);
        }
    }

    private JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** An address of its own for each test, at the domain that is kept for examples. */
    private static String email() {
        return "shopper" + ThreadLocalRandom.current().nextInt(1_000_000_000) + "@example.com";
    }

    private long mug() {
        return read(mvc.get().uri("/api/shop/products/" + MUG).exchange()).get("choices").get(0).get("id").asLong();
    }
}
