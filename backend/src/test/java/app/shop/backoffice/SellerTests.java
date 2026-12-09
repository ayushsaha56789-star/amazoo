package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.customer.Phone;
import app.shop.sellers.Checks;
import app.shop.sellers.Sellers;
import app.shop.staff.Role;
import app.shop.staff.SignedIn;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Selling on the shop: a shopper applies on the page "Sell on Amazoo", the owner reads the application and approves it,
 * refuses it or later stops the seller, and an approved seller signs in on the admin website, where they see only their
 * own seller page.
 */
@ShopTest
class SellerTests {

    private static final Pattern SIGN_IN_CODE = Pattern.compile("(\\d{6}) is your .+ sign-in code\\..*", Pattern.DOTALL);
    private static final Pattern EMAIL_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your email address\\..*",
            Pattern.DOTALL);
    private static final String SITE = "http://localhost:4201";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Sellers sellers;

    Admin owner;

    @BeforeEach
    void anOwner() {
        owner = Admin.owner(mvc, json, jdbc);
    }

    /** The other tests run in the same database, and some need a shop where nobody has a password yet. */
    @AfterEach
    void noPasswordsLeft() {
        jdbc.sql("update staff set password = null where id in (select account_id from seller_application)").update();
    }

    @Test
    void anApplicationIsCheckedAndWaitsForTheOwner() {
        var shopper = new Shopper();
        var form = form();
        assertThat(shopper.refused(form, "phone")).startsWith("Please sign in first");
        shopper.signIn();
        assertThat(shopper.refused(form, "email")).startsWith("Please add your email address");
        shopper.addEmail();

        var page = shopper.page();
        assertThat(page.get("signedIn").asBoolean()).isTrue();
        assertThat(page.get("mobile").asString()).matches("\\+91 \\d{5} \\d{5}");
        assertThat(page.get("email").asString()).isEqualTo(shopper.email);
        assertThat(Admin.each(page.get("states")).filter(s -> s.get("name").asString().equals("Karnataka"))
                .map(s -> s.get("code").asString())).containsExactly("29");
        assertThat(page.get("applications").isEmpty()).isTrue();

        assertThat(shopper.refused(with(form, "pan", "ABCXK1234Q"), "pan")).contains("4th letter");
        assertThat(shopper.refused(with(form, "state", "Kerala"), "gstin")).startsWith("This GSTIN is of Karnataka.");
        var gstin = (String) form.get("gstin");
        var wrongEnd = gstin.substring(0, 14) + (gstin.charAt(14) == '0' ? '1' : '0');
        assertThat(shopper.refused(with(form, "gstin", wrongEnd), "gstin")).contains("typing mistake");
        assertThat(shopper.refused(with(form, "accountAgain", "123456780"), "accountAgain")).contains("not the same");
        assertThat(shopper.refused(with(form, "ifsc", "ABCD1234567"), "ifsc")).startsWith("An IFSC has 11");
        assertThat(shopper.refused(with(form, "pin", "05600"), "pin")).isEqualTo("A PIN code has 6 digits.");
        assertThat(shopper.refused(with(form, "shownName", "Best Pots www.pots.example"), "shownName"))
                .contains("web and email addresses");
        assertThat(shopper.refused(with(form, "shownName", "Pots 98765 43210"), "shownName")).contains("phone numbers");

        var applied = shopper.apply(form);
        var mine = applied.get("applications");
        assertThat(mine.size()).isEqualTo(1);
        var application = mine.get(0);
        assertThat(application.get("status").asString()).isEqualTo("WAITING");
        assertThat(application.get("bankLast4").asString()).isEqualTo("6789");
        assertThat(application.get("gstin").asString()).isEqualTo(gstin);
        assertThat(application.get("email").asString()).isEqualTo(shopper.email);
        assertThat(applied.toString()).doesNotContain(ACCOUNT);
        assertThat(shopper.refused(form, "application")).contains("waiting for an answer already");

        var other = new Shopper();
        other.signIn();
        other.addEmail();
        assertThat(other.refused(form, "pan")).contains("this PAN has applied already");

        var id = id(shopper);
        var kept = jdbc.sql("select bank_account from seller_application where id = :id").param("id", id).query(byte[].class).single();
        assertThat(new String(kept, StandardCharsets.ISO_8859_1)).doesNotContain(ACCOUNT).doesNotContain("6789");

        var list = owner.get("/sellers?status=WAITING");
        assertThat(list.get("waiting").asInt()).isPositive();
        assertThat(Admin.each(list.get("rows")).map(r -> r.get("id").asLong())).contains(id);
        assertThat(Admin.each(owner.get("/sellers?status=APPROVED").get("rows")).map(r -> r.get("id").asLong()))
                .doesNotContain(id);
        var file = owner.get("/sellers/" + id);
        assertThat(file.get("status").asString()).isEqualTo("WAITING");
        assertThat(file.get("mobile").asString()).isEqualTo(new Phone("+91" + shopper.phone).shown());
        assertThat(file.get("bankLast4").asString()).isEqualTo("6789");
        assertThat(file.hasNonNull("login")).isFalse();
        assertThat(file.toString()).doesNotContain(ACCOUNT);
        assertThat(log(id)).containsExactly("Asha Rao applied to sell as " + form.get("shownName") + " (Rao Kitchen"
                + " Traders, GSTIN " + gstin + ").");

        var worker = owner.with(Role.PRICES, Role.PRODUCTS, Role.PACKING, Role.MONEY, Role.ANSWERS);
        assertThat(worker.send(HttpMethod.GET, "/sellers", null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(worker.send(HttpMethod.GET, "/sellers/" + id, null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(worker.send(HttpMethod.POST, "/sellers/" + id + "/approve", null)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(owner.nobody().send(HttpMethod.GET, "/sellers", null)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void anApprovedSellerSignsInAndSeesOnlyTheirOwnPage() {
        var shopper = new Shopper();
        shopper.signIn();
        shopper.addEmail();
        var form = form();
        shopper.apply(form);
        var id = id(shopper);

        var boss = SignedIn.as(jdbc, Role.OWNER);
        var approved = read(mvc.post().uri("/api/admin/sellers/" + id + "/approve").session(boss).with(csrf())
                .header("Origin", SITE).exchange());
        var token = approved.get("token").asString();
        assertThat(approved.get("emailed").asBoolean()).isTrue();
        assertThat(approved.get("seller").get("status").asString()).isEqualTo("APPROVED");
        var login = approved.get("seller").get("login");
        assertThat(login.get("active").asBoolean()).isTrue();
        assertThat(login.get("waiting").asBoolean()).isTrue();
        assertThat(login.get("link").asBoolean()).isTrue();
        var mail = shopper.mails().getFirst();
        assertThat(mail.get("subject").asString()).startsWith("Your seller account on ");
        assertThat(mail.get("body").asString()).contains(SITE + "/invitation#" + token)
                .contains("is approved").contains("Asha Rao");
        assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/approve", null, "status"))
                .isEqualTo("This application was approved already.");
        assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/refuse", Map.of("reason", "No."), "status"))
                .isEqualTo("This application was approved already.");
        assertThat(shopper.page().get("applications").get(0).get("status").asString()).isEqualTo("APPROVED");
        // the approval made a row of seller for the new seller's products, under the name shoppers see, and the shop's
        // own row, the first one, stays as it was
        var made = jdbc.sql("select seller_id from seller_application where id = :id").param("id", id)
                .query(Long.class).single();
        assertThat(jdbc.sql("select name from seller where id = :id and stopped_at is null").param("id", made)
                .query(String.class).single()).isEqualTo(form.get("shownName"));
        assertThat(jdbc.sql("select name from seller where stopped_at is null order by id limit 1")
                .query(String.class).single()).isEqualTo("Amazoo");
        // the commission is not set, so the new seller sells nothing yet; the shop itself sells
        assertThat(approved.get("seller").get("selling").asBoolean()).isFalse();
        assertThat(sellers.sells(made)).isFalse();
        assertThat(sellers.sells(jdbc.sql("select min(id) from seller").query(Long.class).single())).isTrue();

        var seller = new Staff();
        var invitation = seller.ok(seller.post("/api/staff/invitation", Map.of("token", token)));
        assertThat(invitation.get("name").asString()).isEqualTo("Asha Rao");
        assertThat(invitation.get("joining").asBoolean()).isTrue();
        var joined = seller.ok(seller.post("/api/staff/invitation/accept",
                Map.of("token", token, "password", "copper pots shine at dawn")));
        assertThat(joined.get("stage").asString()).isEqualTo("PHONE");
        assertThat(seller.get("/api/seller/me")).hasStatus(HttpStatus.UNAUTHORIZED);
        seller.ok(seller.post("/api/staff/phone", Map.of()));
        seller.ok(seller.post("/api/staff/phone/confirm", Map.of("code", SignedIn.phoneCode(seller.session()))));
        var me = seller.ok(seller.get("/api/staff/me"));
        assertThat(me.get("stage").asString()).isEqualTo("IN");
        assertThat(Admin.strings(me.get("roles"))).containsExactly("SELLER");

        var mine = seller.ok(seller.get("/api/seller/me"));
        assertThat(mine.get("status").asString()).isEqualTo("APPROVED");
        assertThat(mine.get("shownName").asString()).isEqualTo(form.get("shownName"));
        assertThat(mine.get("gstin").asString()).isEqualTo(form.get("gstin"));
        assertThat(mine.get("bankLast4").asString()).isEqualTo("6789");
        assertThat(mine.get("mobile").asString()).matches("\\+91 \\d{5} \\d{5}");
        assertThat(mine.toString()).doesNotContain(ACCOUNT);
        for (var path : List.of("/api/admin/sellers", "/api/admin/sellers/" + id, "/api/admin/products",
                "/api/admin/staff", "/api/admin/log", "/api/admin/orders", "/api/admin/departments")) {
            assertThat(seller.get(path)).as(path).hasStatus(HttpStatus.FORBIDDEN);
        }
        assertThat(seller.post("/api/admin/sellers/" + id + "/stop", Map.of("reason", "Me."))).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(seller.post("/api/admin/coupons", Map.of())).hasStatus(HttpStatus.FORBIDDEN);

        assertThat(new Staff(boss).get("/api/seller/me")).hasStatus(HttpStatus.FORBIDDEN);
        var account = jdbc.sql("select account_id from seller_application where id = :id").param("id", id).query(Long.class).single();
        assertThat(owner.get("/staff").get("people").findValuesAsString("email")).doesNotContain(shopper.email);
        assertThat(log(id)).hasSize(2).last().asString().startsWith("Approved the application of ");
        assertThat(owner.get("/sellers/" + id).get("login").get("waiting").asBoolean()).isFalse();

        var link = owner.post("/sellers/" + id + "/link", Map.of());
        assertThat(link.get("emailed").asBoolean()).isFalse();
        assertThat(link.get("token").asString()).isNotEqualTo(token);
        assertThat(SignedIn.account(SignedIn.of(jdbc, account))).isEqualTo(account);
    }

    @Test
    void aRefusedApplicantReadsWhyAndMayApplyAgainThreeTimesAMonth() {
        var shopper = new Shopper();
        shopper.signIn();
        shopper.addEmail();
        var form = form();
        for (int round = 1; round <= 3; round++) {
            shopper.apply(form);
            var id = id(shopper);
            assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/stop", Map.of("reason", "No."), "status"))
                    .isEqualTo("Only an approved seller can be stopped.");
            assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/refuse", Map.of("reason", " "), "reason"))
                    .startsWith("Please write why.");
            var why = "The GST certificate is of another address (" + round + ").";
            var refused = owner.post("/sellers/" + id + "/refuse", Map.of("reason", why));
            assertThat(refused.get("status").asString()).isEqualTo("REFUSED");
            assertThat(refused.get("reason").asString()).isEqualTo(why);
            assertThat(shopper.page().get("applications").get(0).get("reason").asString()).isEqualTo(why);
            assertThat(shopper.mails().getFirst().get("body").asString()).contains(why).contains("apply again");
            assertThat(log(id).getLast()).endsWith(": " + why);
        }
        assertThat(shopper.page().get("applications").size()).isEqualTo(3);
        assertThat(shopper.refused(form, "application")).contains("3 times in the last 30 days");
        assertThat(owner.get("/sellers?status=REFUSED").get("rows").size()).isGreaterThanOrEqualTo(3);
        var last = id(shopper);
        assertThat(owner.get("/sellers/" + last).get("others").size()).isEqualTo(2);

        // when the shopper deletes their account, the refused applications go with it
        assertThat(sellers.forget("+91" + shopper.phone)).isEqualTo(3);
        assertThat(shopper.page().get("applications").isEmpty()).isTrue();
    }

    @Test
    void aStoppedSellerCannotSignInAnyMore() {
        var shopper = new Shopper();
        shopper.signIn();
        shopper.addEmail();
        shopper.apply(form());
        var id = id(shopper);
        var approved = owner.post("/sellers/" + id + "/approve", Map.of());
        assertThat(approved.get("emailed").asBoolean()).isFalse();
        var account = jdbc.sql("select account_id from seller_application where id = :id").param("id", id).query(Long.class).single();
        var seller = new Staff(SignedIn.of(jdbc, account));
        assertThat(seller.get("/api/seller/me")).hasStatusOk();

        assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/stop", Map.of(), "reason"))
                .startsWith("Please write why.");
        var why = "Parcels went out late again and again.";
        var stopped = owner.post("/sellers/" + id + "/stop", Map.of("reason", why));
        assertThat(stopped.get("status").asString()).isEqualTo("STOPPED");
        assertThat(stopped.hasNonNull("stoppedAt")).isTrue();
        assertThat(jdbc.sql("""
                select s.stopped_at is not null from seller s join seller_application a on a.seller_id = s.id
                where a.id = :id
                """).param("id", id).query(Boolean.class).single()).isTrue();
        assertThat(stopped.get("login").get("active").asBoolean()).isFalse();
        assertThat(seller.get("/api/seller/me")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(shopper.mails().getFirst().get("body").asString()).contains(why).contains("is stopped");
        assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/link", Map.of(), "status"))
                .isEqualTo("Only an approved seller gets a new link.");
        assertThat(owner.refused(HttpMethod.POST, "/sellers/" + id + "/stop", Map.of("reason", why), "status"))
                .isEqualTo("Only an approved seller can be stopped.");
        assertThat(log(id)).hasSize(3).last().asString().startsWith("Stopped the seller ");

        // a seller who was stopped stays on the record when the shopper deletes their account
        assertThat(sellers.forget("+91" + shopper.phone)).isZero();
        var mine = shopper.page().get("applications").get(0);
        assertThat(mine.get("status").asString()).isEqualTo("STOPPED");
        // the shop page says when the seller was stopped, not when they were approved
        assertThat(mine.get("decidedAt").asString()).isEqualTo(stopped.get("stoppedAt").asString());
        assertThat(mine.get("reason").asString()).isEqualTo(why);
    }

    @Test
    void theTeamPageMakesNoSellers() {
        var roles = owner.get("/staff").get("roles").findValuesAsString("role");
        assertThat(roles).isNotEmpty().doesNotContain("SELLER");
    }

    private static final String ACCOUNT = "123456789";

    /** An application of a firm in Karnataka, with a PAN and a GSTIN made up for it. */
    private static Map<String, Object> form() {
        var random = ThreadLocalRandom.current();
        var pan = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            pan.append((char) ('A' + random.nextInt(26)));
        }
        pan.append('F').append((char) ('A' + random.nextInt(26))).append("%04d".formatted(random.nextInt(10_000)))
                .append((char) ('A' + random.nextInt(26)));
        var first14 = "29" + pan + "1Z";
        var form = new LinkedHashMap<String, Object>();
        form.put("shownName", "Rao Kitchen " + random.nextInt(1000));
        form.put("businessName", "Rao Kitchen Traders");
        form.put("contactName", "Asha Rao");
        form.put("pan", pan.toString());
        form.put("gstin", first14 + Checks.checkCharacter(first14));
        form.put("address", "Shop 4, 2nd Main Road, Jayanagar");
        form.put("town", "Bengaluru");
        form.put("state", "Karnataka");
        form.put("pin", "560011");
        form.put("holder", "Rao Kitchen Traders");
        form.put("account", "1234 5678 9");
        form.put("accountAgain", ACCOUNT);
        form.put("ifsc", "abcd0123456");
        return form;
    }

    private static Map<String, Object> with(Map<String, Object> form, String key, String value) {
        var changed = new LinkedHashMap<>(form);
        changed.put(key, value);
        return changed;
    }

    /** The newest application of the shopper. */
    private long id(Shopper shopper) {
        return jdbc.sql("select id from seller_application where mobile = :mobile order by id desc limit 1")
                .param("mobile", "+91" + shopper.phone).query(Long.class).single();
    }

    private List<String> log(long id) {
        return jdbc.sql("select sentence from audit_log where subject = 'seller' and subject_id = :id order by id")
                .param("id", id).query(String.class).list();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    /** A shopper's browser: the cookie keeps them signed in. */
    private final class Shopper {

        final String phone = "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
        final String email = "seller" + ThreadLocalRandom.current().nextInt(1_000_000_000) + "@example.com";
        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

        void signIn() {
            ok(post("/api/shop/sign-in/code", Map.of("phone", phone)));
            ok(post("/api/shop/sign-in", Map.of("phone", phone, "code", code(texts(), SIGN_IN_CODE))));
        }

        void addEmail() {
            ok(post("/api/shop/email/code", Map.of("email", email)));
            var code = code(mails().stream().map(m -> m.get("body").asString()).toList(), EMAIL_CODE);
            ok(post("/api/shop/email", Map.of("email", email, "code", code)));
        }

        JsonNode page() {
            return ok(send(mvc.get().uri("/api/shop/sellers")));
        }

        JsonNode apply(Map<String, ?> form) {
            return ok(post("/api/shop/sellers", form));
        }

        String refused(Map<String, ?> form, String field) {
            var answer = post("/api/shop/sellers", form);
            assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            var message = json.readTree(answer.getResponse().getContentAsByteArray()).path("fields").path(field);
            assertThat(message.isMissingNode()).as("a message for %s in %s", field,
                    new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).isFalse();
            return message.asString();
        }

        /** The emails that came to the shopper's address, newest first. */
        List<JsonNode> mails() {
            return ok(mvc.get().uri("/api/shop/test-mailbox").param("email", email).exchange()).get("mails")
                    .valueStream().toList();
        }

        private List<String> texts() {
            return ok(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts")
                    .valueStream().map(t -> t.get("body").asString()).toList();
        }

        private String code(List<String> bodies, Pattern kind) {
            return bodies.stream().map(kind::matcher).filter(Matcher::matches).findFirst().map(m -> m.group(1))
                    .orElseThrow(() -> new AssertionError("No code came."));
        }

        private MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
        }

        private MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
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

        private JsonNode ok(MvcTestResult answer) {
            return read(answer);
        }
    }

    /** A browser on the admin website: its session keeps how far it has come with signing in. */
    private final class Staff {

        private @Nullable MockHttpSession session;

        Staff() {}

        Staff(MockHttpSession session) {
            this.session = session;
        }

        MockHttpSession session() {
            assertThat(session).isNotNull();
            return session;
        }

        MvcTestResult get(String path) {
            return send(mvc.get().uri(path));
        }

        MvcTestResult post(String path, Map<String, ?> body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                    .with(csrf()));
        }

        JsonNode ok(MvcTestResult answer) {
            return read(answer);
        }

        private MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            var answer = (session == null ? request : request.session(session)).exchange();
            var now = (MockHttpSession) answer.getRequest().getSession(false);
            if (now != null) {
                session = now;
            }
            return answer;
        }
    }
}
