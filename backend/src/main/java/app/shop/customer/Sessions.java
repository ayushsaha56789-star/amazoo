package app.shop.customer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The browsers that are signed in. A browser stays signed in for 90 days after it was last used, so a shopper who
 * comes back now and then never has to ask for a code again.
 */
@Service
public class Sessions {

    static final Duration KEPT = Duration.ofDays(90);

    /** What a cookie of ours looks like: 32 random bytes, in 43 letters. Anything else is not looked up at all. */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    /** A signed-in browser: whose it is, and whose cart and wishlist it shows. */
    public record Session(long customer, Phone phone, UUID owner) {}

    private record Found(Session session, boolean stale) {}

    private final JdbcClient jdbc;

    Sessions(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Signs a browser in. The token goes in its cookie; the database keeps only the hash. */
    public String start(long customer) {
        jdbc.sql("delete from customer_session where until < now()").update();
        var token = Tokens.token();
        jdbc.sql("""
                insert into customer_session (hash, customer_id, until)
                values (:hash, :customer, now() + make_interval(days => :days))
                """)
                .param("hash", Tokens.hash(token))
                .param("customer", customer)
                .param("days", (int) KEPT.toDays())
                .update();
        return token;
    }

    /** The session of a token from a cookie, if it is one and still good. Once a day its 90 days start again. */
    public Optional<Session> find(@Nullable String token) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            return Optional.empty();
        }
        var hash = Tokens.hash(token);
        var found = jdbc.sql("""
                select c.id, c.phone, c.owner, s.seen_at < now() - interval '1 day' as stale
                from customer_session s join customer c on c.id = s.customer_id
                where s.hash = :hash and s.until > now()
                """)
                .param("hash", hash)
                .query((rs, n) -> new Found(new Session(rs.getLong("id"), new Phone(rs.getString("phone")),
                        rs.getObject("owner", UUID.class)), rs.getBoolean("stale")))
                .optional();
        if (found.isPresent() && found.get().stale()) {
            jdbc.sql("""
                    update customer_session set seen_at = now(), until = now() + make_interval(days => :days)
                    where hash = :hash
                    """)
                    .param("hash", hash)
                    .param("days", (int) KEPT.toDays())
                    .update();
        }
        return found.map(Found::session);
    }

    /** A browser an account is signed in on, for the copy of its shopper's data. Never its token. */
    public record Device(Instant since, Instant lastUsed, Instant until) {}

    /** The browsers an account is signed in on now, the first first. */
    public List<Device> of(long customer) {
        return jdbc.sql("""
                select created_at, seen_at, until from customer_session
                where customer_id = :customer and until > now()
                order by created_at, hash
                """)
                .param("customer", customer)
                .query((rs, n) -> new Device(rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("seen_at").toInstant(), rs.getTimestamp("until").toInstant()))
                .list();
    }

    /** Signs one browser out. */
    public void end(String token) {
        jdbc.sql("delete from customer_session where hash = :hash").param("hash", Tokens.hash(token)).update();
    }

    /** Signs every browser of a customer out, such as a phone that was lost. */
    public void endAll(long customer) {
        jdbc.sql("delete from customer_session where customer_id = :customer").param("customer", customer).update();
    }
}
