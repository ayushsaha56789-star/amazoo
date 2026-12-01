package app.shop.search;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What people typed and the shop did not have. It holds the words and how often, and nothing about who typed them. Words
 * that look like an address or a telephone number are not kept at all.
 */
@Service
public class SearchLog {

    private static final Pattern PERSONAL = Pattern.compile("@|(?:\\d[\\s-]*){7,}");
    private static final int MOST_LINES = 5000;
    /** More than this in one minute is not people, but a program. */
    private static final int MOST_A_MINUTE = 120;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final AtomicInteger written = new AtomicInteger();
    private volatile long minute;

    /** "leftOut" are the words that meant nothing to the shop. */
    public record Missed(String words, String leftOut, int times, Instant last) {}

    SearchLog(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public List<Missed> missed(int most) {
        return jdbc.sql("select words, left_out, times, last_at from search_log order by times desc, last_at desc limit :most")
                .param("most", most)
                .query((rs, n) -> new Missed(rs.getString("words"), rs.getString("left_out"), rs.getInt("times"),
                        rs.getObject("last_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** Takes a search off the list, when the owner has dealt with it. */
    public void done(String words) {
        jdbc.sql("delete from search_log where words = :words").param("words", words).update();
    }

    @Transactional
    void add(String sentence, List<String> leftOut) {
        var words = String.join(" ", Words.split(sentence));
        if (words.length() < 2 || words.length() > Search.LONGEST || PERSONAL.matcher(sentence).find() || tooMany()) {
            return;
        }
        boolean known = jdbc.sql("""
                update search_log set times = times + 1, last_at = now(), left_out = :leftOut where words = :words
                """).param("words", words).param("leftOut", String.join(" ", leftOut)).update() > 0;
        if (!known && jdbc.sql("select count(*) from search_log").query(Integer.class).single() < MOST_LINES) {
            jdbc.sql("insert into search_log (words, left_out) values (:words, :leftOut) on conflict do nothing")
                    .param("words", words).param("leftOut", String.join(" ", leftOut)).update();
        }
    }

    private boolean tooMany() {
        long now = clock.instant().getEpochSecond() / 60;
        if (now != minute) {
            minute = now;
            written.set(0);
        }
        return written.incrementAndGet() > MOST_A_MINUTE;
    }
}
