package app.shop.staff;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import app.shop.platform.Refused;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Slows down whoever tries passwords or codes one after the other. */
@Component
class Attempts {

    private static final Duration WAIT = Duration.ofMinutes(15);

    private final JdbcClient jdbc;
    private final Clock clock;

    Attempts(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Counts a try before anybody looks at it, so many of them at the same moment do not help. */
    void count(String field, String what, int most) {
        var now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        jdbc.sql("delete from staff_try where last < :old").param("old", now.minusDays(1)).update();
        int times = jdbc.sql("""
                insert into staff_try as t (key, times, last) values (:key, 1, :now)
                on conflict (key) do update set
                  times = case when t.last < :free then 1 else t.times + 1 end,
                  last = case when t.last < :free or t.times < :most then excluded.last else t.last end
                returning times
                """)
                .param("key", Secrets.hash(what)).param("now", now).param("free", now.minus(WAIT)).param("most", most)
                .query(Integer.class).single();
        if (times > most) {
            throw new Refused(field, "Too many tries. Please wait " + WAIT.toMinutes() + " minutes.");
        }
    }

    void forget(String what) {
        jdbc.sql("delete from staff_try where key = :key").param("key", Secrets.hash(what)).update();
    }
}
