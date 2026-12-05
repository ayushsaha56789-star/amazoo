package app.shop.messages;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The texts and emails that are to go out. A message waits here until a service took it, and is tried again when the
 * service is down (see {@link Sending}); it is kept for a week, long enough to answer "I never got it". A code only ever
 * goes to the phone, or the email, it proves; what the shop tells a shopper goes by text, and by email too when their
 * account has an email address they confirmed. The owners get their emails about problems on the server here too. A
 * shop with a test inbox shows its messages there, and sends nothing.
 */
@Service
public class Outbox {

    /** How many messages the test inbox shows at most. */
    private static final int SHOWN = 20;

    /** How many messages of a week the staff see at most. */
    private static final int WEEK = 50;

    /** How many troubles the owner sees at most. */
    private static final int TROUBLES = 10;

    /** The code at the start of a message with a code in it, such as a sign-in code. */
    static final Pattern CODE = Pattern.compile("^[0-9]{4,8}(?= is your )");

    /** What a code is replaced with where a person of the shop may see it. */
    static final String HIDDEN = "••••••";

    /** Why a message of a shop with a test inbox was not sent. */
    static final String TEST_INBOX = "Only shown in the test inbox.";

    /** At the end of every email that tells a shopper something: why it came, and how to stop it. */
    static final String WHY = "You get this email because you added this address to your account with us. To stop these"
            + " emails, remove the address on your account page.";

    /** One text, as it reaches a phone. */
    public record Sms(String body, Instant at) {}

    /** One email, as it reaches the mailbox. */
    public record Mail(String subject, String body, Instant at) {}

    /** Where a message is on its way. */
    public enum SendState {
        /** Not sent yet, or tried and to be tried again. */
        WAITING,
        SENT,
        /** Tried for long enough, or not to be sent at all. */
        NOT_SENT,
        /** Shown in the test inbox of a test shop instead. */
        TEST_INBOX
    }

    /**
     * A message as a person of the shop may see it, with why it was sent, and where it is on its way; a code in it is
     * hidden. "email" is the address an email went to; a text has none. "trouble" says what went wrong the last time
     * it was tried.
     */
    public record Sent(String purpose, @Nullable String email, String body, Instant at, SendState state,
            @Nullable String trouble) {}

    /**
     * What went wrong with a message the last time it was tried, for the owner. "to" is the phone number or the email
     * address; "given" is true when it will not be tried again.
     */
    public record SendTrouble(String channel, String to, String purpose, String trouble, Instant at, boolean given) {}

    /**
     * How sending goes: what waits now, what was sent in the last 24 hours and what was given up, and the last troubles,
     * newest first.
     */
    public record Report(int waiting, int sent, int given, List<SendTrouble> troubles) {}

    /** Since when the oldest message of a channel ("sms" or "email") waits to be sent. */
    public record Oldest(String channel, Instant since) {}

    /** Where else the shop reaches the person with a phone number. */
    public interface Addresses {

        /** The email address the account of a phone confirmed, if it has one. */
        Optional<String> emailOf(String phone);
    }

    private final JdbcClient jdbc;
    private final Addresses addresses;
    private final Settings settings;
    private final boolean testInbox;

    Outbox(JdbcClient jdbc, Addresses addresses, Settings settings,
            @Value("${shop.texts.test-inbox:false}") boolean testInbox) {
        this.jdbc = jdbc;
        this.addresses = addresses;
        this.settings = settings;
        this.testInbox = testInbox;
    }

    /** Whether this shop shows its messages in a test inbox, and sends nothing. */
    public boolean testInbox() {
        return testInbox;
    }

    /** Puts a text for a phone number (+91 and ten digits) in the outbox, and nothing else: this is for codes. */
    public void text(String phone, SmsText.Filled text) {
        var shop = settings.shopName();
        put("sms", phone, phone, text.text().purpose(), null, text.sms(shop), text.text().name(),
                String.join("\n", text.smsValues()));
    }

    /**
     * Tells the person with a phone number something: a text, and the same as an email with "subject" when their
     * account has a confirmed email. "more" goes in the email only, such as a link, or a copy of what they wrote: a
     * registered text cannot carry it.
     */
    public void tell(String phone, String subject, SmsText.Filled text, @Nullable String more) {
        text(phone, text);
        addresses.emailOf(phone).ifPresent(email -> mail(phone, email, text.text().purpose(), subject,
                text.email(settings.shopName()) + (more == null || more.isBlank() ? "" : "\n\n" + more) + "\n\n"
                        + WHY));
    }

    /** Whether what the shop tells the person with a phone number goes by email too. */
    public boolean emails(String phone) {
        return addresses.emailOf(phone).isPresent();
    }

    /** Puts an email in the outbox, for the person with the phone number. */
    public void mail(String phone, String email, String purpose, String subject, String body) {
        put("email", email, phone, purpose, subject, body, null, null);
    }

    /**
     * Puts an email for a person of the shop in the outbox, such as an owner told about a problem on the server. It is
     * no message of a shopper's phone, so it goes even while the server sends to the phone numbers of its list only.
     */
    public void toStaff(String email, String purpose, String subject, String body) {
        put("email", email, null, purpose, subject, body, null, null);
    }

    /** For each channel, since when its oldest message waits to be sent; nothing for a channel where none waits. */
    public List<Oldest> oldestWaiting() {
        return jdbc.sql("""
                select channel, min(created_at) as since from outbox_message
                where sent_at is null and failed_at is null
                group by channel
                order by channel
                """)
                .query((rs, n) -> new Oldest(rs.getString("channel"), rs.getTimestamp("since").toInstant()))
                .list();
    }

    /** The texts of the last day for a phone number, newest first. */
    public List<Sms> textsTo(String phone) {
        return jdbc.sql("""
                select body, created_at from outbox_message
                where channel = 'sms' and recipient = :to and created_at > now() - interval '1 day'
                order by created_at desc, id desc
                limit :shown
                """)
                .param("to", phone).param("shown", SHOWN)
                .query((rs, n) -> new Sms(rs.getString("body"), rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    /**
     * The emails of the last day to an address, newest first: only those to shoppers, never one to a person of the
     * shop, whose address anyone might know.
     */
    public List<Mail> mailsTo(String email) {
        return jdbc.sql("""
                select subject, body, created_at from outbox_message
                where channel = 'email' and phone is not null and recipient = :to
                  and created_at > now() - interval '1 day'
                order by created_at desc, id desc
                limit :shown
                """)
                .param("to", email).param("shown", SHOWN)
                .query((rs, n) -> new Mail(rs.getString("subject"), rs.getString("body"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    /**
     * The emails of the last day to a person of the shop about one thing, newest first: such as those to an owner about
     * problems on the server, for the test inbox of the admin.
     */
    public List<Mail> staffMailsTo(String email, String purpose) {
        return jdbc.sql("""
                select subject, body, created_at from outbox_message
                where channel = 'email' and phone is null and recipient = :to and purpose = :purpose
                  and created_at > now() - interval '1 day'
                order by created_at desc, id desc
                limit :shown
                """)
                .param("to", email).param("purpose", purpose).param("shown", SHOWN)
                .query((rs, n) -> new Mail(rs.getString("subject"), rs.getString("body"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    /**
     * The texts and emails of the last week for the person with a phone number, newest first, to answer "I never got
     * it". The codes in them are hidden: nobody of the shop may sign in as a shopper, or confirm something for them.
     */
    public List<Sent> lastWeekTo(String phone) {
        return jdbc.sql("""
                select channel, recipient, purpose, body, created_at, sent_at, failed_at, trouble from outbox_message
                where phone = :to and created_at > now() - interval '7 days'
                order by created_at desc, id desc
                limit :most
                """)
                .param("to", phone).param("most", WEEK)
                .query((rs, n) -> {
                    var state = state(rs);
                    return new Sent(rs.getString("purpose"),
                            "email".equals(rs.getString("channel")) ? rs.getString("recipient") : null,
                            CODE.matcher(rs.getString("body")).replaceFirst(HIDDEN),
                            rs.getTimestamp("created_at").toInstant(), state,
                            state == SendState.SENT || state == SendState.TEST_INBOX ? null : rs.getString("trouble"));
                })
                .list();
    }

    /**
     * Forgets the texts and emails to the person with a phone number, sent or not, when they delete their account. What
     * is still waiting is never sent.
     */
    public void forget(String phone) {
        jdbc.sql("delete from outbox_message where phone = :phone").param("phone", phone).update();
    }

    /** How sending goes, for the owner. */
    public Report report() {
        var counts = jdbc.sql("""
                select count(*) filter (where sent_at is null and failed_at is null) as waiting,
                       count(*) filter (where sent_at > now() - interval '1 day') as sent,
                       count(*) filter (where failed_at > now() - interval '1 day' and tried_at is not null) as given
                from outbox_message
                """)
                .query((rs, n) -> new int[] {rs.getInt("waiting"), rs.getInt("sent"), rs.getInt("given")})
                .single();
        var troubles = jdbc.sql("""
                select channel, recipient, purpose, trouble, tried_at, failed_at is not null as given
                from outbox_message
                where sent_at is null and trouble is not null and tried_at is not null
                order by tried_at desc, id desc
                limit :most
                """)
                .param("most", TROUBLES)
                .query((rs, n) -> new SendTrouble(rs.getString("channel"), rs.getString("recipient"),
                        rs.getString("purpose"), rs.getString("trouble"), rs.getTimestamp("tried_at").toInstant(),
                        rs.getBoolean("given")))
                .list();
        return new Report(counts[0], counts[1], counts[2], troubles);
    }

    private static SendState state(ResultSet rs) throws SQLException {
        if (rs.getTimestamp("sent_at") != null) {
            return SendState.SENT;
        }
        if (rs.getTimestamp("failed_at") == null) {
            return SendState.WAITING;
        }
        return TEST_INBOX.equals(rs.getString("trouble")) ? SendState.TEST_INBOX : SendState.NOT_SENT;
    }

    private void put(String channel, String to, @Nullable String phone, String purpose, @Nullable String subject,
            String body, @Nullable String textKey, @Nullable String variables) {
        jdbc.sql("delete from outbox_message where created_at < now() - interval '7 days'").update();
        // a test shop only shows its messages, so that none of them is ever sent, not even after it starts sending
        jdbc.sql("""
                insert into outbox_message (channel, recipient, phone, purpose, subject, body, text_key, variables,
                                            failed_at, trouble)
                values (:channel, :to, :phone, :purpose, :subject, :body, :key, :variables,
                        case when :test then now() end, case when :test then :why end)
                """)
                .param("channel", channel).param("to", to).param("phone", phone).param("purpose", purpose)
                .param("subject", subject).param("body", body).param("key", textKey).param("variables", variables)
                .param("test", testInbox).param("why", TEST_INBOX)
                .update();
    }
}
