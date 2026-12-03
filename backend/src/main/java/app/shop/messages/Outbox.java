package app.shop.messages;

import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The texts that are to go out. A text is kept for a week, long enough to answer "I never got it". */
@Service
public class Outbox {

    /** How many texts the test inbox shows at most. */
    private static final int SHOWN = 20;

    /** One text, as it reaches a phone. */
    public record Sms(String body, Instant at) {}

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
}
