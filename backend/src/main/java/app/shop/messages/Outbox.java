package app.shop.messages;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The texts and emails that are to go out. A message is kept for a week, long enough to answer "I never got it". A code
 * only ever goes to the phone, or the email, it proves; what the shop tells a shopper goes by text, and by email too
 * when their account has an email address they confirmed.
 */
@Service
public class Outbox {

    /** How many messages the test inbox shows at most. */
    private static final int SHOWN = 20;

    /** How many messages of a week the staff see at most. */
    private static final int WEEK = 50;

    /** The code at the start of a message with a code in it, such as a sign-in code. */
    private static final Pattern CODE = Pattern.compile("^[0-9]{4,8}(?= is your )");

    /** At the end of every email that tells a shopper something: why it came, and how to stop it. */
    static final String WHY = "You get this email because you added this address to your account with us. To stop these"
            + " emails, remove the address on your account page.";

    /** One text, as it reaches a phone. */
    public record Sms(String body, Instant at) {}

    /** One email, as it reaches the mailbox. */
    public record Mail(String subject, String body, Instant at) {}

    /**
     * A message as a person of the shop may see it, with why it was sent; a code in it is hidden. "email" is the
     * address an email went to; a text has none.
     */
    public record Sent(String purpose, @Nullable String email, String body, Instant at) {}

    /** Where else the shop reaches the person with a phone number. */
    public interface Addresses {

        /** The email address the account of a phone confirmed, if it has one. */
        Optional<String> emailOf(String phone);
    }

    private final JdbcClient jdbc;
    private final Addresses addresses;

    Outbox(JdbcClient jdbc, Addresses addresses) {
        this.jdbc = jdbc;
        this.addresses = addresses;
    }

    /**
     * Puts a text for a phone number (+91 and ten digits) in the outbox, and nothing else: this is for codes. "purpose"
     * says why, such as "sign-in".
     */
    public void text(String phone, String purpose, String body) {
        put("sms", phone, phone, purpose, null, body);
    }

    /**
     * Tells the person with a phone number something: a text, and the same as an email with "subject" when their
     * account has a confirmed email. "more" goes in the email only, such as a copy of what they wrote.
     */
    public void tell(String phone, String purpose, String subject, String body, @Nullable String more) {
        text(phone, purpose, body);
        addresses.emailOf(phone).ifPresent(email -> mail(phone, email, purpose, subject,
                body + (more == null || more.isBlank() ? "" : "\n\n" + more) + "\n\n" + WHY));
    }

    /** Whether what the shop tells the person with a phone number goes by email too. */
    public boolean emails(String phone) {
        return addresses.emailOf(phone).isPresent();
    }

    /** Puts an email in the outbox, for the person with the phone number. */
    public void mail(String phone, String email, String purpose, String subject, String body) {
        put("email", email, phone, purpose, subject, body);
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

    /** The emails of the last day to an address, newest first. */
    public List<Mail> mailsTo(String email) {
        return jdbc.sql("""
                select subject, body, created_at from outbox_message
                where channel = 'email' and recipient = :to and created_at > now() - interval '1 day'
                order by created_at desc, id desc
                limit :shown
                """)
                .param("to", email).param("shown", SHOWN)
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
                select channel, recipient, purpose, body, created_at from outbox_message
                where phone = :to and created_at > now() - interval '7 days'
                order by created_at desc, id desc
                limit :most
                """)
                .param("to", phone).param("most", WEEK)
                .query((rs, n) -> new Sent(rs.getString("purpose"),
                        "email".equals(rs.getString("channel")) ? rs.getString("recipient") : null,
                        CODE.matcher(rs.getString("body")).replaceFirst("••••••"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    private void put(String channel, String to, String phone, String purpose, @Nullable String subject, String body) {
        jdbc.sql("delete from outbox_message where created_at < now() - interval '7 days'").update();
        jdbc.sql("""
                insert into outbox_message (channel, recipient, phone, purpose, subject, body)
                values (:channel, :to, :phone, :purpose, :subject, :body)
                """)
                .param("channel", channel).param("to", to).param("phone", phone).param("purpose", purpose)
                .param("subject", subject).param("body", body)
                .update();
    }
}
