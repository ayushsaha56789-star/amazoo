package app.shop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import app.shop.ShopTest;
import app.shop.messages.Outbox;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Signing in with password and phone, the accounts of the staff, and who may do what on the admin website. */
@ShopTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StaffTests {

    private static final String WRONG = "This e-mail address and this password do not belong together.";
    private static final String WRONG_CODE = "This code is not right. The app shows a new one every 30 seconds.";
    private static final String NOT_YOURS = "This is not the password of your account.";
    private static final String TOO_MANY = "Too many tries. Please wait 15 minutes.";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    FirstAccount firstAccount;

    @Autowired
    Accounts accounts;

    @Autowired
    Passwords passwords;

    @Autowired
    Vault vault;

    @Autowired
    Outbox outbox;

    @Autowired
    ActivityLog activityLog;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlers;

    /** One browser. Like its cookie, it keeps the session from one answer to the next. */
    final class Browser {

        @Nullable MockHttpSession session;

        Browser() {}

        Browser(MockHttpSession session) {
            this.session = session;
        }

        MvcTestResult get(String path) {
            return send(mvc.get().uri(path));
        }

        MvcTestResult post(String path, String body) {
            return send(mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(body).with(csrf()));
        }

        MvcTestResult put(String path, String body) {
            return send(mvc.put().uri(path).contentType(MediaType.APPLICATION_JSON).content(body).with(csrf()));
        }

        String stage() {
            return read(get("/api/staff/me")).get("stage").asString();
        }

        byte[] pendingPhone() {
            return (byte[]) Objects.requireNonNull(Objects.requireNonNull(session).getAttribute(Tickets.TICKET + ".phone"));
        }

        private MvcTestResult send(MockMvcRequestBuilder request) {
            var answer = (session == null ? request : request.session(session)).exchange();
            session = (MockHttpSession) answer.getRequest().getSession(false);
            return answer;
        }
    }

    /** An account with a password and the app for the codes, as if it had joined long ago. */
    final class Member {

        final long id;
        final String email;
        final String password;
        final byte[] secret = Secrets.bytes(Totp.SECRET_BYTES);
        final List<String> spares = Secrets.spares();
        private long step;

        Member(Role... roles) {
            email = "member-" + UUID.randomUUID() + "@test.invalid";
            id = accounts.add("Member " + email.substring(7, 13), email, Set.of(roles));
            password = "four quiet lanterns " + id;
            accounts.password(id, passwords.hash("password", password, email));
            accounts.phone(id, vault.lock(id, secret), 0, spares);
        }

        /** What the app shows: each code works once, so the next one is a later one. */
        String code() {
            step = Math.max(step + 1, Totp.step(Instant.now()));
            return Totp.digits(secret, step);
        }

        /** A code the app shows at no time near now. */
        String wrongCode() {
            long now = Totp.step(Instant.now());
            var near = new ArrayList<String>();
            for (long s = now - 2; s <= now + 2; s++) {
                near.add(Totp.digits(secret, s));
            }
            return near.contains("000000") ? "111111" : "000000";
        }

        String signIn() {
            return form("email", email, "password", password);
        }
    }

    @BeforeEach
    void noTriesCounted() {
        jdbc.sql("delete from staff_try").update();
    }

    /** Runs before any account has a password, as in a new shop. */
    @Test
    @Order(1)
    void theFirstAccountNeedsTheCodeFromTheServerLog() {
        var b = new Browser();
        var me = read(b.get("/api/staff/me"));
        assertThat(me.get("stage").asString()).isEqualTo("OUT");
        assertThat(me.get("first").asBoolean()).isTrue();
        assertThat(me.get("sample").asBoolean()).isTrue();

        var form = Map.of("name", " Asha  Rao ", "email", "Asha@Example.com", "password", "mango season every june");
        refused(b.post("/api/staff/first", with(form, "code", "wrong-code-here")), "code");
        var made = b.post("/api/staff/first", with(form, "code", firstAccount.code()));
        assertThat(made).hasStatusOk();
        assertThat(read(made).get("stage").asString()).isEqualTo("PHONE");
        assertThat(read(made).get("name").asString()).isEqualTo("Asha Rao");
        assertThat(read(made).get("email").asString()).isEqualTo("asha@example.com");

        var phone = read(b.post("/api/staff/phone", "{}"));
        assertThat(phone.get("address").asString()).startsWith("otpauth://totp/").contains(":asha%40example.com?secret=",
                "&digits=6&period=30");
        var secret = b.pendingPhone();
        assertThat(phone.get("secret").asString()).matches("([A-Z2-7]{4} )+[A-Z2-7]{1,4}")
                .isEqualTo(Totp.letters(secret).replaceAll("(.{4})(?!$)", "$1 "));
        refused(b.post("/api/staff/phone/confirm", form("code", "12345")), "code", WRONG_CODE);
        var spares = b.post("/api/staff/phone/confirm", form("code", Totp.digits(secret, Totp.step(Instant.now()))));
        assertThat(spares).hasStatusOk();
        assertThat(read(spares).get("codes")).hasSize(8);

        me = read(b.get("/api/staff/me"));
        assertThat(me.get("stage").asString()).isEqualTo("IN");
        assertThat(me.get("first").asBoolean()).isFalse();
        assertThat(me.get("spares").asInt()).isEqualTo(8);
        assertThat(me.get("roles")).extracting(JsonNode::asString).containsExactly("OWNER");

        refused(new Browser().post("/api/staff/first", with(form, "code", firstAccount.code())), "code",
                "The shop has its first account already. Please sign in.");
        var id = accounts.find("asha@example.com").orElseThrow().id();
        assertThat(sentences(id)).containsExactly("Made the first account of the shop.", "Set up the app for the codes.");
    }

    @Test
    void signingInTakesThePasswordAndThenACodeFromThePhone() {
        var m = new Member(Role.PRODUCTS);
        var b = new Browser();
        refused(b.post("/api/staff/sign-in", form("email", m.email, "password", "not the right password")), "password", WRONG);
        refused(b.post("/api/staff/sign-in", form("email", "nobody@test.invalid", "password", m.password)), "password",
                WRONG);
        refused(b.post("/api/staff/sign-in", form("email", "no address", "password", m.password)), "email");

        var half = b.post("/api/staff/sign-in", form("email", " " + m.email.toUpperCase() + " ", "password", m.password));
        assertThat(half).hasStatusOk();
        assertThat(read(half).get("stage").asString()).isEqualTo("CODE");
        assertThat(b.get("/api/admin/anything")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(b.post("/api/staff/spares", form("password", m.password))).hasStatus(HttpStatus.UNAUTHORIZED);

        refused(b.post("/api/staff/code", form("code", m.wrongCode())), "code", WRONG_CODE);
        var code = m.code();
        var whole = b.post("/api/staff/code", form("code", code.substring(0, 3) + " " + code.substring(3)));
        assertThat(whole).hasStatusOk();
        assertThat(read(whole).get("stage").asString()).isEqualTo("IN");
        assertThat(read(whole).get("roles")).extracting(JsonNode::asString).containsExactly("PRODUCTS");
        assertThat(b.get("/api/admin/anything")).hasStatus(HttpStatus.NOT_FOUND);

        // somebody who saw the password and the code over the shoulder
        var other = new Browser();
        assertThat(other.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        refused(other.post("/api/staff/code", form("code", code)), "code", WRONG_CODE);

        var before = b.session;
        assertThat(b.post("/api/staff/sign-out", "{}")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(new Browser(Objects.requireNonNull(before)).stage()).isEqualTo("OUT");
    }

    @Test
    void afterFiveWrongPasswordsEvenTheRightOneWaits() {
        var m = new Member(Role.PRICES);
        var b = new Browser();
        for (int i = 1; i <= 5; i++) {
            refused(b.post("/api/staff/sign-in", form("email", m.email, "password", "wrong password number " + i)),
                    "password", WRONG);
        }
        refused(b.post("/api/staff/sign-in", m.signIn()), "password", TOO_MANY);
    }

    @Test
    void afterFiveWrongCodesEvenTheRightOneWaits() {
        var m = new Member(Role.PRICES);
        var b = new Browser();
        assertThat(b.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        for (int i = 1; i <= 5; i++) {
            refused(b.post("/api/staff/code", form("code", m.wrongCode())), "code", WRONG_CODE);
        }
        refused(b.post("/api/staff/code", form("code", m.code())), "code", TOO_MANY);
    }

    @Test
    void theWaitsAfterWrongCodesGrowAndThePersonAndTheOwnersHearOfThem() {
        var owner = new Member(Role.OWNER);
        var m = new Member(Role.PRICES);
        var name = accounts.find(m.id).orElseThrow().name();
        var b = new Browser();
        assertThat(b.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        for (var wait : List.of("15 minutes", "1 hour", "4 hours", "24 hours", "24 hours")) {
            for (int i = 1; i <= 5; i++) {
                refused(b.post("/api/staff/code", form("code", m.wrongCode())), "code", WRONG_CODE);
            }
            refused(b.post("/api/staff/code", form("code", m.wrongCode())), "code",
                    "Too many tries. Please wait " + wait + ".");
            waitIsOver();
        }

        var mails = outbox.staffMailsTo(m.email, WrongCodes.PURPOSE);
        assertThat(mails).hasSize(5);
        assertThat(mails.getFirst().subject()).endsWith(": 5 wrong codes for the account of " + name);
        assertThat(mails.getFirst().body())
                .startsWith("Hello,\n\nSomebody typed the right password of " + name + " (" + m.email + ")")
                .containsPattern("the last one at \\d{1,2}:\\d\\d [ap]m on [A-Z][a-z]+day \\d{1,2} [A-Z][a-z]+\\.")
                .contains("Codes for this account can be typed again from ", "the Staff page",
                        "A new password ends the wait.");
        assertThat(outbox.staffMailsTo(owner.email, WrongCodes.PURPOSE))
                .filteredOn(mail -> mail.subject().endsWith(name)).hasSize(5);

        // a right code ends the count, so that the next wait is a short one again
        assertThat(read(b.post("/api/staff/code", form("code", m.code()))).get("stage").asString()).isEqualTo("IN");
        var c = new Browser();
        assertThat(c.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        for (int i = 1; i <= 5; i++) {
            refused(c.post("/api/staff/code", form("code", m.wrongCode())), "code", WRONG_CODE);
        }
        refused(c.post("/api/staff/code", form("code", m.wrongCode())), "code", TOO_MANY);

        // and so does switching the account off and on, as an owner would after the email
        accounts.active(m.id, false);
        accounts.active(m.id, true);
        var d = new Browser();
        assertThat(d.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        refused(d.post("/api/staff/code", form("code", m.wrongCode())), "code", WRONG_CODE);
        assertThat(read(d.post("/api/staff/code", form("code", m.code()))).get("stage").asString()).isEqualTo("IN");
    }

    @Test
    void fourWrongCodesAndThenTheRightOneTellNobody() {
        var m = new Member(Role.PRODUCTS);
        var b = new Browser();
        assertThat(b.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        for (int i = 1; i <= 4; i++) {
            refused(b.post("/api/staff/code", form("code", m.wrongCode())), "code", WRONG_CODE);
        }
        assertThat(read(b.post("/api/staff/code", form("code", m.code()))).get("stage").asString()).isEqualTo("IN");
        assertThat(outbox.staffMailsTo(m.email, WrongCodes.PURPOSE)).isEmpty();
        assertThat(jdbc.sql("select count(*) from staff_try where locks > 0").query(Integer.class).single()).isZero();
    }

    @Test
    void aSpareCodeWorksOnce() {
        var m = new Member(Role.PRODUCTS);
        var b = new Browser();
        assertThat(b.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        var in = b.post("/api/staff/code", form("code", m.spares.getFirst().toUpperCase()));
        assertThat(read(in).get("stage").asString()).isEqualTo("IN");
        assertThat(read(in).get("spares").asInt()).isEqualTo(7);
        assertThat(sentences(m.id)).containsExactly("Signed in with a spare code. 7 are left.");

        var again = new Browser();
        assertThat(again.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        refused(again.post("/api/staff/code", form("code", m.spares.getFirst())), "code", WRONG_CODE);

        // new spare codes need the password, and the old ones stop working
        refused(b.post("/api/staff/spares", form("password", "not my password at all")), "password", NOT_YOURS);
        var fresh = read(b.post("/api/staff/spares", form("password", m.password))).get("codes");
        assertThat(fresh).hasSize(8);
        refused(again.post("/api/staff/code", form("code", m.spares.get(1))), "code", WRONG_CODE);
        assertThat(read(again.post("/api/staff/code", form("code", fresh.get(0).asString()))).get("stage").asString())
                .isEqualTo("IN");
    }

    @Test
    void anInvitedPersonChoosesAPasswordAndSetsUpThePhone() {
        var owner = new Browser(SignedIn.as(jdbc, Role.OWNER));
        var email = "new-" + UUID.randomUUID() + "@test.invalid";
        refused(owner.post("/api/admin/staff", form("name", "Ravi Kumar", "email", email, "roles", List.of())), "roles");
        var link = read(owner.post("/api/admin/staff", form("name", "  Ravi   Kumar ", "email", email, "roles",
                List.of("PRICES"))));
        refused(owner.post("/api/admin/staff", form("name", "Ravi", "email", email, "roles", List.of("PRICES"))), "email");
        long id = link.get("id").asLong();
        var token = link.get("token").asString();
        assertThat(member(owner, id).get("waiting").asBoolean()).isTrue();
        assertThat(member(owner, id).get("link").asBoolean()).isTrue();

        var b = new Browser();
        var invitation = read(b.post("/api/staff/invitation", form("token", token)));
        assertThat(invitation.get("name").asString()).isEqualTo("Ravi Kumar");
        assertThat(invitation.get("joining").asBoolean()).isTrue();
        assertThat(invitation.get("newPhone").asBoolean()).isTrue();
        refused(b.post("/api/staff/invitation/accept", form("token", token, "password", "short")), "password");
        refused(b.post("/api/staff/invitation/accept", form("token", token, "password", "aaaaaaaaaaaaaaaa")), "password");
        refused(b.post("/api/staff/invitation/accept", form("token", token, "password", "my " + email)), "password");

        var joined = b.post("/api/staff/invitation/accept", form("token", token, "password", "paper boats in the rain"));
        assertThat(read(joined).get("stage").asString()).isEqualTo("PHONE");
        assertThat(b.get("/api/admin/anything")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(b.post("/api/staff/phone", "{}")).hasStatusOk();
        var secret = b.pendingPhone();
        assertThat(b.post("/api/staff/phone/confirm", form("code", Totp.digits(secret, Totp.step(Instant.now())))))
                .hasStatusOk();
        assertThat(b.stage()).isEqualTo("IN");

        assertThat(new Browser().post("/api/staff/invitation", form("token", token))).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(new Browser().post("/api/staff/invitation/accept", form("token", token, "password", "paper boats again")))
                .hasStatus(HttpStatus.NOT_FOUND);
        var now = member(owner, id);
        assertThat(now.get("waiting").asBoolean()).isFalse();
        assertThat(now.get("phone").asBoolean()).isTrue();
        assertThat(now.get("link").asBoolean()).isFalse();
        assertThat(sentences(id)).containsExactly("Invited Ravi Kumar (" + email + ") to work on: Prices.",
                "Chose a password and joined the shop.", "Set up the app for the codes.");
    }

    @Test
    void aNewPasswordEndsTheOtherSignInsOfTheAccount() {
        var m = new Member(Role.PRODUCTS);
        var here = signedIn(m);
        var there = signedIn(m);
        refused(here.post("/api/staff/password", form("now", "not my password at all", "next", "seven blue kites flying")),
                "now", NOT_YOURS);
        refused(here.post("/api/staff/password", form("now", m.password, "next", "short")), "next");
        assertThat(here.post("/api/staff/password", form("now", m.password, "next", "seven blue kites flying")))
                .hasStatus(HttpStatus.NO_CONTENT);
        assertThat(here.stage()).isEqualTo("IN");
        assertThat(there.stage()).isEqualTo("OUT");
        assertThat(there.get("/api/admin/anything")).hasStatus(HttpStatus.UNAUTHORIZED);
        refused(new Browser().post("/api/staff/sign-in", m.signIn()), "password", WRONG);
    }

    @Test
    void aNewPhoneNeedsThePasswordAndTheOldPhoneStopsWorking() {
        var m = new Member(Role.PRODUCTS);
        var b = signedIn(m);
        refused(b.post("/api/staff/phone", form("password", "not my password at all")), "password", NOT_YOURS);
        assertThat(b.post("/api/staff/phone", form("password", m.password))).hasStatusOk();
        var secret = b.pendingPhone();
        var spares = b.post("/api/staff/phone/confirm", form("code", Totp.digits(secret, Totp.step(Instant.now()))));
        assertThat(read(spares).get("codes")).hasSize(8);
        assertThat(b.stage()).isEqualTo("IN");

        var other = new Browser();
        assertThat(other.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        refused(other.post("/api/staff/code", form("code", m.code())), "code", WRONG_CODE);
        refused(other.post("/api/staff/code", form("code", m.spares.getFirst())), "code", WRONG_CODE);
        assertThat(sentences(m.id)).containsExactly(
                "Moved the codes to a new phone. The old phone and the old spare codes no longer work.");
    }

    @Test
    void aSwitchedOffAccountIsOutAtOnce() {
        var m = new Member(Role.PRICES);
        var b = signedIn(m);
        var owner = new Browser(SignedIn.as(jdbc, Role.OWNER));
        assertThat(owner.post("/api/admin/staff/" + m.id + "/off", "{}")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(b.get("/api/admin/anything")).hasStatus(HttpStatus.UNAUTHORIZED);
        refused(new Browser().post("/api/staff/sign-in", m.signIn()), "email",
                "This account is switched off. An owner of the shop can switch it on again.");

        assertThat(owner.post("/api/admin/staff/" + m.id + "/on", "{}")).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(b.stage()).isEqualTo("OUT");
        assertThat(signedIn(m).stage()).isEqualTo("IN");
    }

    @Test
    void ownersChangeTheWorkOfOthersButNotTheirOwn() {
        var session = SignedIn.as(jdbc, Role.OWNER);
        long self = SignedIn.account(session);
        var owner = new Browser(session);
        refused(owner.post("/api/admin/staff/" + self + "/off", "{}"), "active");
        refused(owner.put("/api/admin/staff/" + self, form("name", "Test owner", "roles", List.of("PRODUCTS"))), "roles");

        var m = new Member(Role.PRICES);
        var b = signedIn(m);
        assertThat(owner.put("/api/admin/staff/" + m.id, form("name", "Meera", "roles", List.of("PRICES", "PRODUCTS"))))
                .hasStatus(HttpStatus.NO_CONTENT);
        assertThat(read(b.get("/api/staff/me")).get("roles")).extracting(JsonNode::asString)
                .containsExactly("PRODUCTS", "PRICES");
        assertThat(owner.put("/api/admin/staff/999999999", form("name", "Nobody", "roles", List.of("PRICES"))))
                .hasStatus(HttpStatus.NOT_FOUND);

        var changes = read(owner.get("/api/admin/log?subject=staff&id=" + m.id)).get(0);
        assertThat(changes.get("staffId").asLong()).isEqualTo(self);
        assertThat(changes.get("sentence").asString()).isEqualTo("Changed the account of Meera.");
        assertThat(changes.get("changes").findValuesAsString("what")).containsExactly("Name", "Works on");
        assertThat(changes.get("changes").get(1).get("before").asString()).isEqualTo("Prices");
        assertThat(changes.get("changes").get(1).get("after").asString()).isEqualTo("Products and stock, Prices");
    }

    @Test
    void anOwnerWhoLostEverythingGetsALinkFromTheServerOnce() {
        var m = new Member(Role.OWNER);
        assertThat(firstAccount.rescue("nobody@test.invalid")).isEmpty();
        var first = firstAccount.rescue(m.email).orElseThrow();

        // a setting nobody took away makes no new link at the next start, only after a start without it
        assertThat(firstAccount.rescue(m.email)).isEmpty();
        accounts.rescuedNobody();
        var token = firstAccount.rescue(m.email).orElseThrow();
        assertThat(token).isNotEqualTo(first);
        assertThat(accounts.link(first)).isEmpty();

        // an account that was switched off stays so: an owner who can sign in switches it on
        var off = new Member(Role.OWNER);
        accounts.active(off.id, false);
        assertThat(firstAccount.rescue(off.email)).isEmpty();
        assertThat(accounts.find(off.id).orElseThrow().active()).isFalse();

        var b = new Browser();
        assertThat(read(b.post("/api/staff/invitation", form("token", token))).get("newPhone").asBoolean()).isTrue();
        assertThat(read(b.post("/api/staff/invitation/accept", form("token", token, "password", "a fresh start today")))
                .get("stage").asString()).isEqualTo("PHONE");
        var old = new Browser();
        assertThat(old.post("/api/staff/sign-in", form("email", m.email, "password", "a fresh start today"))).hasStatusOk();
        assertThat(old.stage()).isEqualTo("PHONE");
    }

    @Test
    void theStaffAndTheLogAreForOwners() {
        var worker = new Browser(SignedIn.as(jdbc, Role.PRODUCTS, Role.PRICES));
        var refused = worker.get("/api/admin/log");
        assertThat(refused).hasStatus(HttpStatus.FORBIDDEN).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(read(refused).get("detail").asString()).isEqualTo("Your account may not do this.");
        assertThat(worker.get("/api/admin/staff")).hasStatus(HttpStatus.FORBIDDEN);

        var nobody = new Browser().get("/api/admin/log");
        assertThat(nobody).hasStatus(HttpStatus.UNAUTHORIZED).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(read(nobody).get("detail").asString()).isEqualTo("Please sign in.");

        var owner = new Browser(SignedIn.as(jdbc, Role.OWNER));
        var view = read(owner.get("/api/admin/staff"));
        assertThat(view.get("roles").findValuesAsString("name"))
                .containsExactly("Owner", "Products and stock", "Prices", "Packing", "Money", "Answering shoppers");
        assertThat(view.get("people").findValuesAsString("email")).doesNotContain("").allMatch(e -> e.contains("@"));
    }

    @Test
    void withoutTheTokenOfThePageNothingChanges() {
        var noToken = mvc.post().uri("/api/staff/sign-in").contentType(MediaType.APPLICATION_JSON)
                .content(form("email", "somebody@test.invalid", "password", "whatever it may be")).exchange();
        assertThat(noToken).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(read(noToken).get("detail").asString()).isEqualTo("Please load the page again.");
        assertThat(mvc.post().uri("/api/admin/staff/1/off").session(SignedIn.as(jdbc, Role.OWNER)))
                .hasStatus(HttpStatus.FORBIDDEN);

        // every step brings a new token, which the pages can read and other websites cannot
        var m = new Member(Role.PRICES);
        var half = new Browser().post("/api/staff/sign-in", m.signIn());
        var cookie = Objects.requireNonNull(half.getResponse().getCookie("XSRF-TOKEN"));
        assertThat(cookie.getValue()).isNotBlank();
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Strict");
        assertThat(cookie.isHttpOnly()).isFalse();
        assertThat(half.getResponse().getHeader("Content-Security-Policy")).isEqualTo("default-src 'none'; frame-ancestors 'none'");
    }

    @Test
    void theSampleOwnerOnlyOpensOnThisComputer() {
        for (var host : List.of("evil.example", "localhost.evil.example", "evil.example:4201", "127.0.0.1.evil.example")) {
            assertThat(mvc.post().uri("/api/staff/sample").header("Host", host).with(csrf())).hasStatus(HttpStatus.NOT_FOUND);
        }
        var answer = mvc.post().uri("/api/staff/sample").header("Host", "localhost:4201").with(csrf()).exchange();
        assertThat(answer).hasStatusOk();
        var me = read(answer);
        assertThat(me.get("stage").asString()).isEqualTo("IN");
        assertThat(me.get("name").asString()).isEqualTo("Sample owner");
        assertThat(me.get("roles")).extracting(JsonNode::asString).containsExactly("OWNER");
    }

    /** What staff did is kept for a year, as the privacy page says, and then goes: a younger line stays as it was. */
    @Test
    void theLogGoesAfterAYear() {
        long old = line("400 days");
        long young = line("364 days");
        assertThatThrownBy(() -> jdbc.sql("delete from audit_log where id = :id").param("id", young).update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("The log can only grow");
        assertThatThrownBy(() -> jdbc.sql("update audit_log set sentence = 'Another line.' where id = :id")
                .param("id", old).update()).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("The log can only grow");

        assertThat(activityLog.tidy()).isPositive();

        assertThat(jdbc.sql("select id from audit_log where id in (:ids)").param("ids", List.of(old, young))
                .query(Long.class).list()).containsExactly(young);
    }

    /** A line of the log written "ago". */
    private long line(String ago) {
        return jdbc.sql("""
                insert into audit_log (staff_name, subject, subject_id, sentence, at)
                values ('Test', 'staff', 0, 'A line.', now() - cast(:ago as interval)) returning id
                """).param("ago", ago).query(Long.class).single();
    }

    @Test
    void theLogCanOnlyGrow() {
        jdbc.sql("insert into audit_log (staff_name, subject, subject_id, sentence) values ('Test', 'staff', 0, 'A line.')")
                .update();
        for (var change : List.of("update audit_log set sentence = 'Another line.'", "delete from audit_log",
                "truncate audit_log")) {
            assertThatThrownBy(() -> jdbc.sql(change).update()).isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("The log can only grow");
        }
    }

    /**
     * Every handler under /api/admin is tried by somebody signed out and by each kind of work, with a made-up id and
     * without a body, so nothing is changed. A new handler that nobody may use fails here.
     */
    @Test
    void everyHandlerOfTheAdminWebsiteLetsInOnlyTheRightPeople() {
        Map<Role, MockHttpSession> people = new EnumMap<>(Role.class);
        for (var role : Role.values()) {
            people.put(role, SignedIn.as(jdbc, role));
        }
        int checked = 0;
        for (var info : handlers.getHandlerMethods().keySet()) {
            var methods = info.getMethodsCondition().getMethods();
            for (var pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/api/admin/")) {
                    continue;
                }
                var path = pattern.replaceAll("\\{[^}]*}", "999999999");
                for (var method : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    var what = method + " " + pattern;
                    var may = allowed(method, path);
                    assertThat(may).as("Nobody may use %s. Please add it to the rules in StaffSecurity.", what).isNotEmpty();
                    assertThat(call(method, path, null)).as("%s signed out", what).hasStatus(HttpStatus.UNAUTHORIZED);
                    for (var role : Role.values()) {
                        int status = call(method, path, people.get(role)).getResponse().getStatus();
                        if (may.contains(role)) {
                            assertThat(status).as("%s as %s", what, role).isNotIn(401, 403);
                        } else {
                            assertThat(status).as("%s as %s", what, role).isEqualTo(403);
                        }
                    }
                    checked++;
                }
            }
        }
        assertThat(checked).isGreaterThanOrEqualTo(7);
    }

    /** The steps of signing in are open, because they check by themselves how far somebody has come. Nothing else is. */
    @Test
    void onlyTheStepsOfSigningInAreOpen() {
        int checked = 0;
        for (var info : handlers.getHandlerMethods().keySet()) {
            var methods = info.getMethodsCondition().getMethods();
            for (var pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/api/staff/")) {
                    continue;
                }
                for (var method : methods.isEmpty() ? Set.of(RequestMethod.GET) : methods) {
                    var what = method + " " + pattern;
                    var answer = call(method, pattern, null);
                    if (pattern.equals("/api/staff/password") || pattern.equals("/api/staff/spares")) {
                        assertThat(answer).as("%s signed out", what).hasStatus(HttpStatus.UNAUTHORIZED);
                    } else {
                        assertThat(answer.getResponse().getStatus()).as("%s is missing in the rules of StaffSecurity", what)
                                .isNotIn(401, 403);
                    }
                    checked++;
                }
            }
        }
        assertThat(checked).isEqualTo(12);
        assertThat(new Browser().get("/api/staff/somewhere-new")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(new Browser(SignedIn.as(jdbc, Role.OWNER)).get("/api/staff/somewhere-new"))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    /** The rules of StaffSecurity, written out once more. */
    private static Set<Role> allowed(RequestMethod method, String path) {
        var owner = Set.of(Role.OWNER);
        if (path.matches("/api/admin/(staff|log|shop-details|problems|delivery-areas|sellers|payouts/rates)(/.*)?")) {
            return owner;
        }
        if (method == RequestMethod.GET && path.matches("/api/admin/orders/[^/]+/invoice")) {
            return Set.of(Role.OWNER, Role.PACKING, Role.MONEY);
        }
        if (path.matches("/api/admin/orders(/.*)?")) {
            return Set.of(Role.OWNER, Role.PACKING);
        }
        if (method == RequestMethod.POST && path.matches("/api/admin/returns/[^/]+/(details|refunded)")) {
            return Set.of(Role.OWNER, Role.MONEY);
        }
        if (method == RequestMethod.POST && path.matches("/api/admin/returns/.+")) {
            return Set.of(Role.OWNER, Role.PACKING);
        }
        if (path.matches("/api/admin/returns(/.*)?")) {
            return Set.of(Role.OWNER, Role.PACKING, Role.MONEY);
        }
        if (path.matches("/api/admin/(cash|payments|payouts)(/.*)?")) {
            return Set.of(Role.OWNER, Role.MONEY);
        }
        if (path.matches("/api/admin/(complaints|reviews)(/.*)?")) {
            return Set.of(Role.OWNER, Role.ANSWERS);
        }
        if (method == RequestMethod.GET) {
            // all the staff; a seller is none
            return EnumSet.complementOf(EnumSet.of(Role.SELLER));
        }
        if (path.matches("/api/admin/(prices|coupons)(/.*)?") || path.matches("/api/admin/products/[^/]+/state")) {
            return Set.of(Role.OWNER, Role.PRICES);
        }
        if (path.matches("/api/admin/(products|departments|stock|words|searches)(/.*)?")) {
            return Set.of(Role.OWNER, Role.PRODUCTS);
        }
        return Set.of();
    }

    private MvcTestResult call(RequestMethod method, String path, @Nullable MockHttpSession session) {
        var request = mvc.method(method.asHttpMethod()).uri(path).with(csrf());
        return (session == null ? request : request.session(session)).exchange();
    }

    private Browser signedIn(Member m) {
        var b = new Browser();
        assertThat(b.post("/api/staff/sign-in", m.signIn())).hasStatusOk();
        assertThat(read(b.post("/api/staff/code", form("code", m.code()))).get("stage").asString()).isEqualTo("IN");
        return b;
    }

    private JsonNode member(Browser owner, long id) {
        for (var person : read(owner.get("/api/admin/staff")).get("people")) {
            if (person.get("id").asLong() == id) {
                return person;
            }
        }
        throw new AssertionError("No account " + id);
    }

    /** As if every wait after wrong codes were over: they last a day at most. */
    private void waitIsOver() {
        jdbc.sql("""
                update staff_try set locked_until = locked_until - interval '1 day 1 second'
                where locked_until > now()
                """).update();
    }

    private List<String> sentences(long account) {
        return jdbc.sql("select sentence from audit_log where subject = 'staff' and subject_id = :id order by id")
                .param("id", account).query(String.class).list();
    }

    /** A 422 that marks this field, with this message when one is given. */
    private void refused(MvcTestResult answer, String field, String... message) {
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var fields = read(answer).get("fields");
        assertThat(fields.has(field)).as("marks %s: %s", field, fields).isTrue();
        if (message.length > 0) {
            assertThat(fields.get(field).asString()).isEqualTo(message[0]);
        }
    }

    private JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private String form(Object... pairs) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return json.writeValueAsString(map);
    }

    private String with(Map<String, String> form, String key, String value) {
        var map = new LinkedHashMap<String, Object>(form);
        map.put(key, value);
        return json.writeValueAsString(map);
    }
}
