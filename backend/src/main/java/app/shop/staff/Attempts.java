package app.shop.staff;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Slows down whoever tries passwords or codes one after the other. */
@Component
class Attempts {

    /** How long tries count together, and how long the wait is after too many of them. */
    private static final Duration WAIT = Duration.ofMinutes(15);
    /** A count is forgotten after a day without a try; one that had a wait that grows, after a week. */
    private static final Duration KEPT = Duration.ofDays(1);
    private static final Duration KEPT_AFTER_WAITS = Duration.ofDays(7);

    private final JdbcClient jdbc;
    private final Clock clock;

    Attempts(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Counts a try before anybody looks at it, so many of them at the same moment do not help. */
    void count(String field, String what, int most) {
        var now = now();
        tidy(now);
        var row = jdbc.sql("""
                insert into staff_try as t (key, times, last) values (:key, 1, :now)
                on conflict (key) do update set
                  times = case when t.last < :free then 1 else t.times + 1 end,
                  last = case when t.last < :free or t.times < :most then excluded.last else t.last end
                returning times, last
                """)
                .param("key", Secrets.hash(what)).param("now", now).param("free", now.minus(WAIT)).param("most", most)
                .query((rs, n) -> new Count(rs.getInt("times"), rs.getObject("last", OffsetDateTime.class)))
                .single();
        var last = row.at();
        if (row.times() > most) {
            throw tooMany(field, last == null ? WAIT : Duration.between(now, last.plus(WAIT)));
        }
    }

    /**
     * Counts a try like {@link #count}, for what can be guessed: each wait lasts longer than the one before
     * (15 minutes, then 1 hour, 4 hours, and a day from then on), and the tries count together until a wait is over,
     * however slowly they come. Gives the end of the wait that begins if this is the last try before it, and it is not
     * right.
     */
    @Nullable OffsetDateTime countGrowing(String field, String what, int most) {
        var now = now();
        tidy(now);
        var row = jdbc.sql("""
                insert into staff_try as t (key, times, last) values (:key, 1, :now)
                on conflict (key) do update set
                  times = case when t.locked_until <= :now then 1 else t.times + 1 end,
                  last = excluded.last,
                  locks = case when t.locked_until is null and t.times + 1 = :most then t.locks + 1 else t.locks end,
                  locked_until = case
                    when t.locked_until <= :now then null
                    when t.locked_until is null and t.times + 1 = :most then :now + case t.locks
                      when 0 then interval '15 minutes' when 1 then interval '1 hour' when 2 then interval '4 hours'
                      else interval '1 day' end
                    else t.locked_until end
                returning times, locked_until
                """)
                .param("key", Secrets.hash(what)).param("now", now).param("most", most)
                .query((rs, n) -> new Count(rs.getInt("times"), rs.getObject("locked_until", OffsetDateTime.class)))
                .single();
        var until = row.at();
        if (row.times() > most) {
            throw tooMany(field, until == null ? WAIT : Duration.between(now, until));
        }
        return row.times() == most ? until : null;
    }

    void forget(String what) {
        jdbc.sql("delete from staff_try where key = :key").param("key", Secrets.hash(what)).update();
    }

    /** "Too many tries. Please wait 15 minutes.": what is left of the wait, rounded up, in hours from an hour on. */
    private static Refused tooMany(String field, Duration left) {
        long minutes = Math.max(1, (left.toSeconds() + 59) / 60);
        long hours = (minutes + 59) / 60;
        var wait = minutes < 60 ? minutes + (minutes == 1 ? " minute" : " minutes")
                : hours + (hours == 1 ? " hour" : " hours");
        return new Refused(field, "Too many tries. Please wait " + wait + ".");
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private void tidy(OffsetDateTime now) {
        jdbc.sql("delete from staff_try where last < :week or (locks = 0 and last < :day)")
                .param("week", now.minus(KEPT_AFTER_WAITS)).param("day", now.minus(KEPT))
                .update();
    }

    /** How many tries there were, and when the last of them counted or when the wait ends. */
    private record Count(int times, @Nullable OffsetDateTime at) {}
}
