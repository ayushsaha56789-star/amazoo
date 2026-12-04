package app.shop.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import app.shop.ShopTest;
import app.shop.messages.Outbox.SendState;
import app.shop.messages.Outbox.Sent;
import app.shop.messages.Sending.OutgoingMail;
import app.shop.messages.Sending.OutgoingSms;
import app.shop.messages.Sending.Trouble;
import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * How texts and emails leave a shop that really sends, through made-up services: with the words a text was registered
 * with, tried again later when a service did not take them, and given up when trying again cannot help. The shop of
 * the tests itself has a test inbox, so these tests make an outbox of their own. Every test is undone after it.
 */
@ShopTest
@Transactional
class SendingTests {

    private static final String PLACED = "1207100000000000001";
    private static final String SIGN_IN = "1207100000000000002";
    private static final String ENTITY = "1201123456789012345";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Settings settings;

    @Autowired
    Registration registration;

    @Autowired
    Outbox.Addresses addresses;

    final List<OutgoingSms> texts = new ArrayList<>();
    final List<OutgoingMail> mails = new ArrayList<>();
    Outbox outbox;

    @BeforeEach
    void start() {
        outbox = new Outbox(jdbc, addresses, settings, false);
        settings.change(Map.of("sms.header", "AMAZOO", "sms.entity", ENTITY));
        registration.change(Map.of(SmsText.ORDER_PLACED, PLACED, SmsText.SIGN_IN_CODE, SIGN_IN));
    }

    @Test
    void aTextLeavesWithItsTemplateAndWhatChangesInIt() {
        var phone = phone();
        outbox.text(phone, placed());
        assertThat(last(phone).state()).isEqualTo(SendState.WAITING);

        var sending = sending(texts::add, mails::add, "");
        assertThat(sending.sendWaiting()).isEqualTo(1);
        assertThat(texts).singleElement().satisfies(sms -> {
            assertThat(sms.to()).isEqualTo(phone);
            assertThat(sms.text()).isEqualTo(SmsText.forSms(settings.shopName()) + ": order 123-456-789 is placed. It"
                    + " arrives by Friday 4 December. Please pay Rs. 1,299 in cash when it comes.");
            assertThat(sms.template()).isEqualTo(PLACED);
            assertThat(sms.sender()).isEqualTo("AMAZOO");
            assertThat(sms.entity()).isEqualTo(ENTITY);
            assertThat(sms.values()).containsExactly("123-456-789", "Friday 4 December", "Rs. 1,299");
        });
        assertThat(last(phone).state()).isEqualTo(SendState.SENT);
        assertThat(last(phone).trouble()).isNull();
        // it is sent once
        assertThat(sending.sendWaiting()).isZero();
        assertThat(texts).hasSize(1);
    }

    @Test
    void aTextWaitsUntilItIsRegisteredWithTheWordsItHas() {
        var phone = phone();
        var shop = settings.shopName();
        settings.change(Map.of("sms.header", ""));
        outbox.text(phone, placed());
        var sending = sending(texts::add, mails::add, "");
        sending.sendWaiting();
        assertThat(last(phone).state()).isEqualTo(SendState.WAITING);
        assertThat(last(phone).trouble()).isEqualTo("The sender ID of the texts is not written yet: see Texts in the"
                + " admin.");

        settings.change(Map.of("sms.header", "AMAZOO"));
        registration.change(Map.of(SmsText.SIGN_IN_CODE, SIGN_IN));
        due();
        sending.sendWaiting();
        assertThat(last(phone).trouble()).isEqualTo("This text is not registered yet: write its template ID in Texts in"
                + " the admin.");

        // registered: it leaves; but a new name of the shop changes the words of the next one, which waits
        registration.change(Map.of(SmsText.ORDER_PLACED, PLACED));
        settings.change(Map.of("shop.name", "Zoomart"));
        outbox.text(phone, placed());
        due();
        sending.sendWaiting();
        var week = outbox.lastWeekTo(phone);
        assertThat(week.get(0).body()).startsWith("Zoomart: ");
        assertThat(week.get(0).state()).isEqualTo(SendState.WAITING);
        assertThat(week.get(0).trouble()).startsWith("Its words are not those it was registered with");
        assertThat(week.get(1).state()).isEqualTo(SendState.SENT);
        assertThat(texts).singleElement().satisfies(sms -> assertThat(sms.text()).startsWith(shop + ": "));

        // registered again with the new words, it leaves too
        registration.change(Map.of(SmsText.ORDER_PLACED, "1207100000000000003"));
        due();
        sending.sendWaiting();
        assertThat(last(phone).state()).isEqualTo(SendState.SENT);
        assertThat(texts).hasSize(2);
    }

    @Test
    void whatIsNotTakenIsTriedAgainLaterAndGivenUpAfterSixTries() {
        var phone = phone();
        outbox.text(phone, placed());
        var sending = sending(sms -> {
            throw new Trouble("The SMS service could not be reached.");
        }, mails::add, "");
        for (var wait : Sending.WAITS) {
            due();
            assertThat(sending.sendWaiting()).isEqualTo(1);
            assertThat(waitOf(phone)).isEqualTo(wait.toSeconds());
            assertThat(last(phone).state()).isEqualTo(SendState.WAITING);
            assertThat(last(phone).trouble()).isEqualTo("The SMS service could not be reached.");
            // not before its time
            assertThat(sending.sendWaiting()).isZero();
        }
        due();
        assertThat(sending.sendWaiting()).isEqualTo(Sending.TRIES - Sending.WAITS.size());
        assertThat(last(phone).state()).isEqualTo(SendState.NOT_SENT);
        assertThat(tries(phone)).isEqualTo(Sending.TRIES);
        due();
        assertThat(sending.sendWaiting()).isZero();

        // the owner sees it
        var report = outbox.report();
        assertThat(report.given()).isPositive();
        assertThat(report.troubles()).first().satisfies(trouble -> {
            assertThat(trouble.to()).isEqualTo(phone);
            assertThat(trouble.channel()).isEqualTo("sms");
            assertThat(trouble.trouble()).isEqualTo("The SMS service could not be reached.");
            assertThat(trouble.given()).isTrue();
        });
    }

    @Test
    void aCodeIsTriedAgainSoonerAndNotSentOnceItStoppedWorking() {
        var phone = phone();
        outbox.text(phone, SmsText.SIGN_IN_CODE.with("code", "123456"));
        var failing = sending(sms -> {
            throw new Trouble("The SMS service could not be reached.");
        }, mails::add, "");
        failing.sendWaiting();
        assertThat(waitOf(phone)).isEqualTo(Sending.CODE_WAITS.get(0).toSeconds());
        due();
        failing.sendWaiting();
        assertThat(waitOf(phone)).isEqualTo(Sending.CODE_WAITS.get(1).toSeconds());
        // what a person of the shop sees has no code
        assertThat(last(phone).body()).startsWith(Outbox.HIDDEN + " is your ").doesNotContain("123456");

        jdbc.sql("update outbox_message set created_at = now() - interval '11 minutes' where phone = :phone")
                .param("phone", phone).update();
        due();
        sending(texts::add, mails::add, "").sendWaiting();
        assertThat(texts).isEmpty();
        assertThat(last(phone).state()).isEqualTo(SendState.NOT_SENT);
        assertThat(last(phone).trouble()).isEqualTo("The code stopped working before it could be sent.");
    }

    @Test
    void aCodeTheServiceMayHaveTakenIsNotSentAgainAndAnotherTextKeepsItsId() {
        var phone = phone();
        outbox.text(phone, SmsText.SIGN_IN_CODE.with("code", "123456"));
        var slow = sending(sms -> {
            texts.add(sms);
            throw Trouble.maybeSent("The SMS service did not answer in time.");
        }, mails::add, "");
        slow.sendWaiting();
        assertThat(last(phone).state()).isEqualTo(SendState.NOT_SENT);
        assertThat(last(phone).trouble()).isEqualTo("The SMS service did not answer in time.");
        assertThat(tries(phone)).isEqualTo(1);

        // another text is tried again, with the same id, so that the service can leave out a repeat
        var other = phone();
        outbox.text(other, placed());
        slow.sendWaiting();
        assertThat(last(other).state()).isEqualTo(SendState.WAITING);
        due();
        sending(texts::add, mails::add, "").sendWaiting();
        assertThat(last(other).state()).isEqualTo(SendState.SENT);
        assertThat(texts).extracting(OutgoingSms::to).containsExactly(phone, other, other);
        assertThat(texts.get(1).id()).isEqualTo(texts.get(2).id()).isNotEqualTo(texts.get(0).id())
                .matches("[0-9]{11,}");
    }

    @Test
    void beforeTheShopOpensOnlyTheNumbersOnTheListGetMessages() {
        var listed = phone();
        var other = phone();
        var sending = sending(texts::add, mails::add,
                " " + listed.substring(3, 8) + " " + listed.substring(8) + " ; 12345");
        assertThat(sending.setup().onlyTo()).containsExactly(listed);
        outbox.text(listed, placed());
        outbox.text(other, placed());
        sending.sendWaiting();
        assertThat(texts).extracting(OutgoingSms::to).containsExactly(listed);
        assertThat(last(other).state()).isEqualTo(SendState.NOT_SENT);
        assertThat(last(other).trouble()).contains("SHOP_TEXTS_ONLY_TO");
    }

    @Test
    void phoneNumbersOfTheListAsPeopleWriteThem() {
        assertThat(Sending.numbers("+91 98000 00001, 098000-00002;9800000003,, 12345 ,"))
                .containsExactly("+919800000001", "+919800000002", "+919800000003");
        assertThat(Sending.numbers("")).isEmpty();
    }

    @Test
    void anEmailComesFromTheShopAndAnswersGoToCustomerCare() {
        settings.change(Map.of("care.email", "help@example.com"));
        var phone = phone();
        outbox.mail(phone, "asha@example.com", "order", "Your order 123-456-789", "Words of the email.");
        sending(texts::add, mails::add, "").sendWaiting();
        assertThat(mails).containsExactly(new OutgoingMail("asha@example.com", "Your order 123-456-789",
                "Words of the email.", settings.shopName(), "help@example.com"));
        assertThat(last(phone).state()).isEqualTo(SendState.SENT);
        assertThat(last(phone).email()).isEqualTo("asha@example.com");
    }

    @Test
    void withoutAServiceNothingIsLost() {
        var phone = phone();
        outbox.text(phone, placed());
        outbox.mail(phone, "asha@example.com", "order", "Your order", "Words.");
        sending(null, null, "").sendWaiting();
        var week = outbox.lastWeekTo(phone);
        assertThat(week).extracting(Sent::trouble).containsExactly("No email service is set up on this server yet.",
                "No SMS service is set up on this server yet.");
        assertThat(week).extracting(Sent::state).containsOnly(SendState.WAITING);
    }

    @Test
    void aMistakeOnTheServerIsTriedAgainAndItsWordsAreNotShown() {
        var phone = phone();
        outbox.text(phone, placed());
        sending(sms -> {
            throw new IllegalStateException("Something inside with 123456");
        }, mails::add, "").sendWaiting();
        assertThat(last(phone).state()).isEqualTo(SendState.WAITING);
        assertThat(last(phone).trouble()).isEqualTo("Something went wrong on the server while it was sent.");
    }

    @Test
    void aTextThatIsNotOfTheListIsGivenUp() {
        var phone = phone();
        jdbc.sql("insert into outbox_message (channel, recipient, phone, purpose, body) values ('sms', :phone, :phone,"
                + " 'order', 'Words of long ago.')").param("phone", phone).update();
        sending(texts::add, mails::add, "").sendWaiting();
        assertThat(texts).isEmpty();
        assertThat(last(phone).state()).isEqualTo(SendState.NOT_SENT);
        assertThat(last(phone).trouble()).isEqualTo("This text is not one of the list of texts.");
    }

    @Test
    void aBatchAtATime() {
        var phone = phone();
        for (int i = 0; i < Sending.BATCH + 2; i++) {
            outbox.text(phone, placed());
        }
        var sending = sending(texts::add, mails::add, "");
        assertThat(sending.sendWaiting()).isEqualTo(Sending.BATCH);
        assertThat(sending.sendWaiting()).isEqualTo(2);
        assertThat(texts).hasSize(Sending.BATCH + 2);
    }

    @Test
    void aShopThatSendsHasNoTestInbox() {
        var sms = new SmsSetup("https://sms.example.com/send?to={to}&text={text}", "", "", "", "");
        var mail = new MailSetup("smtp.example.com", 587, "shop", "secret", "orders@example.com", "starttls");
        var noSms = new SmsSetup("", "", "", "", "");
        var noMail = new MailSetup("", 587, "", "", "", "starttls");
        // the server does not start with the test inbox on and a service set up
        assertThatThrownBy(() -> new Sending(jdbc, settings, registration, sms, noMail, true, ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SHOP_TEST_INBOX");
        assertThatThrownBy(() -> new Sending(jdbc, settings, registration, noSms, mail, true, ""))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("SHOP_TEST_INBOX");
        assertThat(new Sending(jdbc, settings, registration, sms, mail, false, "").setup().testInbox()).isFalse();
        assertThat(new Sending(jdbc, settings, registration, noSms, noMail, true, "").setup().testInbox()).isTrue();
    }

    @Test
    void theTestMailboxNeverShowsAnEmailToAPersonOfTheShop() {
        var email = "owner" + ThreadLocalRandom.current().nextInt(1_000_000) + "@example.com";
        outbox.toStaff(email, "problems", "Something broke", "What broke, and where");
        assertThat(outbox.mailsTo(email)).isEmpty();
        assertThat(outbox.staffMailsTo(email, "problems")).singleElement()
                .satisfies(m -> assertThat(m.subject()).isEqualTo("Something broke"));
    }

    private Sending sending(Sending.@Nullable SmsService sms, Sending.@Nullable MailService mail, String onlyTo) {
        return new Sending(jdbc, settings, registration, sms, mail, onlyTo);
    }

    private static SmsText.Filled placed() {
        return SmsText.ORDER_PLACED.with("order", "123-456-789", "day", "Friday 4 December", "amount", "₹1,299");
    }

    private static String phone() {
        return "+9198" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000);
    }

    /** Lets the time come for whatever waits to be tried again. */
    private void due() {
        jdbc.sql("update outbox_message set next_try = now() where sent_at is null and failed_at is null").update();
    }

    private Sent last(String phone) {
        return outbox.lastWeekTo(phone).getFirst();
    }

    /** How long the last message of a phone waits until it is tried again, in seconds. */
    private long waitOf(String phone) {
        return jdbc.sql("""
                select extract(epoch from next_try - tried_at)::bigint from outbox_message
                where phone = :phone order by id desc limit 1
                """)
                .param("phone", phone).query(Long.class).single();
    }

    private int tries(String phone) {
        return jdbc.sql("select tries from outbox_message where phone = :phone order by id desc limit 1")
                .param("phone", phone).query(Integer.class).single();
    }
}
