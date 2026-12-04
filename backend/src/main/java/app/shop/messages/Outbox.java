package app.shop.messages;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The texts that are to go out. A text is kept for a week, long enough to answer "I never got it". */
@Service
public class Outbox {

    /** How many texts the test inbox shows at most. */
    private static final int SHOWN = 20;

    /** How many texts of a week the staff see at most. */
    private static final int WEEK = 50;

    /** The code at the start of a text with a sign-in code or a code to confirm an order. */
    private static final Pattern CODE = Pattern.compile("^[0-9]{4,8}(?= is your )");

    /** One text, as it reaches a phone. */
    public record Sms(String body, Instant at) {}

    /** A text as a person of the shop may see it, with why it was sent; a code in it is hidden. */
    public record Sent(String purpose, String body, Instant at) {}

    private final JdbcClient jdbc;

    Outbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Puts a text for a phone number (+91 and ten digits) in the outbox. "purpose" says why, such as "sign-in". */
    public void text(String phone, String purpose, String body) {
        jdbc.sql("delete from outbox_message where created_at < now() - interval '7 days'").update();
        jdbc.sql("insert into outbox_message (channel, recipient, purpose, body) values ('sms', :to, :purpose, :body)")
                .param("to", phone).param("purpose", purpose).param("body", body).update();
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
     * The texts of the last week for a phone number, newest first, to answer "I never got it". The codes in them are
     * hidden: nobody of the shop may sign in as a shopper, or confirm an order for them.
     */
    public List<Sent> lastWeekTo(String phone) {
        return jdbc.sql("""
                select purpose, body, created_at from outbox_message
                where channel = 'sms' and recipient = :to and created_at > now() - interval '7 days'
                order by created_at desc, id desc
                limit :most
                """)
                .param("to", phone).param("most", WEEK)
                .query((rs, n) -> new Sent(rs.getString("purpose"),
                        CODE.matcher(rs.getString("body")).replaceFirst("••••••"), rs.getTimestamp("created_at").toInstant()))
                .list();
    }
}
