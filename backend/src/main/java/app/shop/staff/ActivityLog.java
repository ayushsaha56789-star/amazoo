package app.shop.staff;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Who changed what, and when. Written in the same transaction as the change itself, so the log never tells of a change
 * that did not happen. Nothing in it can be changed afterwards, not even by the server, and nothing taken away before
 * it is a year old: then it goes, as the privacy page says.
 */
@Service
public class ActivityLog {

    /** Pages of the log are this long. */
    public static final int PAGE = 50;
    private static final String SERVER = "The server";
    private static final TypeReference<List<Change>> CHANGES = new TypeReference<>() {};

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    /** One value that is different now, in words a person understands, such as "Price", "₹499", "₹449". */
    public record Change(String what, String before, String after) {}

    /** "subject" is what kind of thing was changed, such as "product", and "subjectId" which one. */
    public record LogEntry(long id, Instant at, @Nullable Long staffId, String staffName, String subject, long subjectId,
            String sentence, List<Change> changes) {}

    ActivityLog(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** For example: write("product", 12, "Changed the name of the product."). The person is the one signed in. */
    public void write(String subject, long subjectId, String sentence) {
        write(subject, subjectId, sentence, List.of());
    }

    public void write(String subject, long subjectId, String sentence, List<Change> changes) {
        write(Person.now().orElse(null), subject, subjectId, sentence, changes);
    }

    /** Takes away what is more than a year old. The database refuses to take away anything younger. */
    public int tidy() {
        return jdbc.sql("delete from audit_log where at < now() - interval '1 year'").update();
    }

    /** The newest first. Every filter may be left out; "before" is the id of the last entry already shown. */
    public List<LogEntry> read(@Nullable Long staffId, @Nullable String subject, @Nullable Long subjectId, @Nullable Long before) {
        return jdbc.sql("""
                select id, at, staff_id, staff_name, subject, subject_id, sentence, changes::text as changes
                from audit_log
                where (cast(:staff as bigint) is null or staff_id = :staff)
                  and (cast(:subject as text) is null or subject = :subject)
                  and (cast(:subjectId as bigint) is null or subject_id = :subjectId)
                  and (cast(:before as bigint) is null or id < :before)
                order by id desc limit :page
                """)
                .param("staff", staffId, Types.BIGINT).param("subject", subject, Types.VARCHAR)
                .param("subjectId", subjectId, Types.BIGINT).param("before", before, Types.BIGINT).param("page", PAGE)
                .query((rs, n) -> new LogEntry(rs.getLong("id"), rs.getObject("at", OffsetDateTime.class).toInstant(),
                        rs.getObject("staff_id", Long.class), rs.getString("staff_name"), rs.getString("subject"),
                        rs.getLong("subject_id"), rs.getString("sentence"), json.readValue(rs.getString("changes"), CHANGES)))
                .list();
    }

    /** For what happens before anybody is signed in, such as opening an invitation. */
    void write(@Nullable Person who, String subject, long subjectId, String sentence, List<Change> changes) {
        jdbc.sql("""
                insert into audit_log (at, staff_id, staff_name, subject, subject_id, sentence, changes)
                values (:at, :staff, :name, :subject, :subjectId, :sentence, cast(:changes as jsonb))
                """)
                .param("at", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .param("staff", who == null ? null : who.id(), Types.BIGINT).param("name", who == null ? SERVER : who.name())
                .param("subject", subject).param("subjectId", subjectId).param("sentence", sentence)
                .param("changes", json.writeValueAsString(changes)).update();
    }
}
