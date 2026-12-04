package app.shop.watch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import app.shop.customer.Codes;
import app.shop.messages.Outbox;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.Owners;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps watch over the server, and tells the owners by email when something is wrong: a failure the server wrote in its
 * log, a request that took too long, a page of the shop that failed, texts that wait too long to be sent, more codes
 * asked for in an hour than shoppers need, a disk that is almost full. The same problem is one row however often it
 * happens. An email tells of it once, and again when it still happens 6 hours later; at most one email goes every 15
 * minutes, with all that is new since. The owners see every problem on the Problems page of the admin, and mark it
 * dealt with there; when it comes back after that, they hear of it again.
 *
 * <p>Nothing here carries a person's data: see {@link Noticed}. The server's own log keeps the whole story, on the
 * server only. Whether the server answers at all, a monitor outside it looks at: see docs/when-something-breaks.md.
 */
@Service
public class Watch {

    /** What kind of problem it is. */
    public enum Kind {
        /** A failure the server wrote in its log. */
        FAILURE,
        /** A request that took longer than it may. */
        SLOW,
        /** Something the watch looks at by itself, such as the disk. */
        CHECK,
        /** A test an owner asked for, to see that the emails arrive. */
        TEST,
        /** Something went wrong in a page of the shop: in a shopper's browser, or while the server made the page. */
        PAGE
    }

    /**
     * One problem: "times" is how often it happened, from "firstAt" to "lastAt"; "sample" is what the server knew of it
     * the last time, for whoever looks after the computer. "toldAt" is when the owners were last emailed about it;
     * "doneAt" when an owner marked it dealt with.
     */
    public record Problem(long id, Kind kind, String what, String place, String sample, int times, Instant firstAt,
            Instant lastAt, @Nullable Instant toldAt, @Nullable Instant doneAt) {}

    /** An email to the owners. */
    record Mail(String subject, String body) {}

    /** The owners hear of a problem again when it still happens this long after the last email about it. */
    static final Duration AGAIN = Duration.ofHours(6);

    /** At most one email in this time. */
    static final Duration GAP = Duration.ofMinutes(15);

    /** How long a problem is kept after it last happened. */
    static final Duration KEPT = Duration.ofDays(90);

    /** A text or an email that waited longer than this to be sent is a problem. */
    static final Duration TEXTS_WAIT = Duration.ofMinutes(10);

    /** How often the disk is looked at. */
    static final Duration DISK_EVERY = Duration.ofMinutes(10);

    /** A disk with less room than this, or less than a tenth of it, is almost full. */
    static final long DISK_LEAST = 5L * 1024 * 1024 * 1024;

    /** A slow request is told of when it happened this often: once can be the slow line of one shopper. */
    static final int SLOW_TIMES = 5;

    /** A failure in a page is told of when it happened this often: one browser can be odd, such as a very old one. */
    static final int PAGE_TIMES = 3;

    /** At most this many new failures in pages are kept in a day: anyone may tell of one, so more are only counted. */
    static final int NEW_PAGES = 20;

    /** How many problems one email lists at most, and how much of the details of each. */
    static final int LISTED = 10;
    private static final int DETAILS = 1500;

    /** How many problems the Problems page shows at most: open ones, and those dealt with in the last 30 days. */
    static final int SHOWN = 100;
    static final int DONE_SHOWN = 20;

    /** A test may be asked for again after this. */
    static final Duration TESTS = Duration.ofMinutes(1);

    /** Why the email was sent, as the outbox keeps it. */
    public static final String PURPOSE = "problem";

    /** Only one server tells at a time; this is the number of the lock, the same on every server. */
    private static final long TELLING = 2_207_404_115L;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter WHEN = new DateTimeFormatterBuilder()
            .appendPattern("h:mm ")
            .appendText(ChronoField.AMPM_OF_DAY, Map.of(0L, "am", 1L, "pm"))
            .appendPattern(" 'on' EEEE d MMMM")
            .toFormatter(Locale.ENGLISH);
    private static final Logger log = LoggerFactory.getLogger(Watch.class);

    private static final String COLUMNS = "id, kind, what, place, sample, times, first_at, last_at, told_at, done_at";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Outbox outbox;
    private final Codes codes;
    private final Owners owners;
    private final Settings settings;
    private final Clock clock;
    private final Path disk;
    private @Nullable Instant diskLooked;

    Watch(JdbcClient jdbc, PlatformTransactionManager transactions, Outbox outbox, Codes codes, Owners owners,
            Settings settings, Clock clock, @Value("${shop.media.folder:media}") String media) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.outbox = outbox;
        this.codes = codes;
        this.owners = owners;
        this.settings = settings;
        this.clock = clock;
        this.disk = Path.of(media).toAbsolutePath().normalize();
    }

    /** From the start, the failures the server writes in its log come here. */
    @EventListener(ApplicationReadyEvent.class)
    void ready() {
        Caught.listen();
    }

    /** Every 15 seconds; the tests look when they choose to (shop.watch.cron=-). */
    @Scheduled(cron = "${shop.watch.cron:*/15 * * * * *}")
    void scheduled() {
        look();
    }

    /** Keeps what was noticed, looks at the texts and the disk, and tells the owners what is new. */
    void look() {
        Caught.listen();
        var now = clock.instant();
        var noticed = new ArrayList<>(Caught.take());
        var left = Caught.left();
        if (left > 0) {
            noticed.add(Noticed.check("More problems at once than the watch could keep", "The watch of the server",
                    left + " more were only counted, in the 15 seconds before " + when(now) + ". The log of the server"
                            + " has them all.", now));
        }
        noticed.addAll(checks(now));
        try {
            keep(noticed);
        } catch (RuntimeException e) {
            // the database may be away for a moment: what was noticed waits for the next look
            noticed.forEach(Caught::add);
            log.warn("The watch could not keep what it noticed: {}", e.getClass().getName());
            return;
        }
        try {
            forget(now);
            tell(now);
        } catch (RuntimeException e) {
            log.warn("The watch could not tell the owners: {}", e.getClass().getName());
        }
    }

    /** Keeps what was noticed: the same problem is one row, counted; one that was dealt with and came back opens again. */
    void keep(List<Noticed> noticed) {
        if (noticed.isEmpty()) {
            return;
        }
        // the same order on every server, so that two never wait for each other
        var byKey = new TreeMap<String, List<Noticed>>();
        noticed.forEach(n -> byKey.computeIfAbsent(n.key(), key -> new ArrayList<>()).add(n));
        transaction.executeWithoutResult(t -> {
            var counted = fewerPages(byKey);
            if (counted > 0) {
                var now = clock.instant();
                var check = Noticed.check("More new failures in pages than the watch keeps in a day",
                        "The watch of the server", counted + " more were only counted, until " + when(now) + ". Any"
                                + " browser may tell the shop of a failure in a page, so at most " + NEW_PAGES
                                + " new ones are kept in a day. Many more can mean that someone sends them on purpose.",
                        now);
                byKey.computeIfAbsent(check.key(), key -> new ArrayList<>()).add(check);
            }
            byKey.forEach(this::keep);
        });
    }

    /** Keeps one problem, noticed once or more. */
    private void keep(String key, List<Noticed> same) {
        var first = same.stream().map(Noticed::at).min(Comparator.naturalOrder()).orElseThrow();
        var last = same.stream().max(Comparator.comparing(Noticed::at)).orElseThrow();
        jdbc.sql("""
                insert into problem as p (kind, key, what, place, sample, times, first_at, last_at)
                values (:kind, :key, :what, :place, :sample, :times, :first, :last)
                on conflict (key) do update set
                  times      = case when p.done_at is null then p.times + excluded.times else excluded.times end,
                  first_at   = case when p.done_at is null then p.first_at else excluded.first_at end,
                  last_at    = greatest(case when p.done_at is null then p.last_at end, excluded.last_at),
                  sample     = excluded.sample,
                  told_at    = case when p.done_at is null then p.told_at end,
                  told_times = case when p.done_at is null then p.told_times else 0 end,
                  done_at    = null
                where p.done_at is null or excluded.last_at > p.done_at
                """)
                .param("kind", name(last.kind())).param("key", key).param("what", last.what())
                .param("place", last.place()).param("sample", last.sample()).param("times", same.size())
                .param("first", at(first)).param("last", at(last.at()))
                .update();
    }

    /**
     * Leaves out the new failures in pages beyond 20 in a day, and says how many it left out: any browser may tell the
     * server of one. Those it has already are counted on as always.
     */
    private int fewerPages(Map<String, List<Noticed>> byKey) {
        var pages = byKey.entrySet().stream()
                .filter(e -> e.getValue().getFirst().kind() == Kind.PAGE)
                .map(Map.Entry::getKey)
                .toList();
        if (pages.isEmpty()) {
            return 0;
        }
        var known = Set.copyOf(jdbc.sql("select key from problem where key in (:keys)").param("keys", pages)
                .query(String.class).list());
        int kept = jdbc.sql("select count(*) from problem where kind = 'page' and first_at > :since")
                .param("since", at(clock.instant().minus(Duration.ofDays(1))))
                .query(Integer.class).single();
        var counted = 0;
        for (var it = byKey.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            if (e.getValue().getFirst().kind() != Kind.PAGE || known.contains(e.getKey())) {
                continue;
            }
            if (kept < NEW_PAGES) {
                kept++;
            } else {
                counted += e.getValue().size();
                it.remove();
            }
        }
        return counted;
    }

    /** Forgets what last happened 90 days ago. */
    void forget(Instant now) {
        jdbc.sql("delete from problem where last_at < :before").param("before", at(now.minus(KEPT))).update();
    }

    /**
     * Emails the owners the problems they have not heard of: new ones, and those that still happen 6 hours after the
     * last email about them. At most one email in 15 minutes: what comes meanwhile goes in the next one.
     */
    void tell(Instant now) {
        transaction.executeWithoutResult(t -> {
            // another server that tells right now tells of these too
            if (!Boolean.TRUE.equals(jdbc.sql("select pg_try_advisory_xact_lock(:lock)").param("lock", TELLING)
                    .query(Boolean.class).single())) {
                return;
            }
            var told = jdbc.sql("select max(told_at) from problem where kind <> 'test'")
                    .query((rs, n) -> nullable(rs, 1))
                    .optional()
                    .flatMap(Optional::ofNullable);
            if (told.isPresent() && told.get().isAfter(now.minus(GAP))) {
                return;
            }
            var due = jdbc.sql("select " + COLUMNS + """
                     from problem
                    where done_at is null and kind <> 'test'
                      and times - told_times >= case kind when 'slow' then :slow when 'page' then :page else 1 end
                      and (told_at is null or told_at <= :again)
                    order by last_at desc, id desc
                    """)
                    .param("slow", SLOW_TIMES).param("page", PAGE_TIMES).param("again", at(now.minus(AGAIN)))
                    .query(Watch::problem)
                    .list();
            if (due.isEmpty()) {
                return;
            }
            var mail = mail(due);
            owners.emails().forEach(email -> outbox.toStaff(email, PURPOSE, mail.subject(), mail.body()));
            jdbc.sql("update problem set told_at = :now, told_times = times where id in (:ids)")
                    .param("now", at(now)).param("ids", due.stream().map(Problem::id).toList())
                    .update();
        });
    }

    /** The problems that are open, newest first. */
    public List<Problem> open() {
        return jdbc.sql("select " + COLUMNS + " from problem where done_at is null order by last_at desc, id desc"
                        + " limit :most")
                .param("most", SHOWN)
                .query(Watch::problem)
                .list();
    }

    /** The problems that were dealt with in the last 30 days, the last one first. */
    public List<Problem> done() {
        return jdbc.sql("select " + COLUMNS + " from problem where done_at > :since order by done_at desc, id desc"
                        + " limit :most")
                .param("since", at(clock.instant().minus(Duration.ofDays(30)))).param("most", DONE_SHOWN)
                .query(Watch::problem)
                .list();
    }

    /** How many problems are open. */
    public int openCount() {
        return jdbc.sql("select count(*) from problem where done_at is null").query(Integer.class).single();
    }

    /** One problem. */
    public Problem problem(long id) {
        return jdbc.sql("select " + COLUMNS + " from problem where id = :id")
                .param("id", id)
                .query(Watch::problem)
                .optional()
                .orElseThrow(() -> new NotFound("This problem is not here any more: it was more than 90 days old."));
    }

    /**
     * Marks a problem dealt with, when it is open; nothing when it was dealt with already. When it happens again after
     * this, it opens again, and the owners hear of it.
     */
    public Optional<Problem> markDone(long id) {
        return jdbc.sql("update problem set done_at = :now where id = :id and done_at is null returning " + COLUMNS)
                .param("now", at(clock.instant())).param("id", id)
                .query(Watch::problem)
                .optional();
    }

    /**
     * Emails the owners a test at once, to see that the emails about problems arrive; the test shows on the Problems
     * page as a problem too, and may be marked dealt with as one.
     */
    public Problem test() {
        var now = clock.instant();
        var last = jdbc.sql("select max(last_at) from problem where kind = 'test'")
                .query((rs, n) -> nullable(rs, 1))
                .optional()
                .flatMap(Optional::ofNullable);
        if (last.isPresent() && last.get().isAfter(now.minus(TESTS))) {
            throw new Refused("test", "A test email went less than a minute ago. Please look in your mailbox, and try"
                    + " again in a moment.");
        }
        var test = Noticed.test(now);
        keep(List.of(test));
        var shop = settings.shopName();
        var mail = new Mail(shop + ": a test of the emails about problems", """
                Hello,

                This is the test an owner asked for on the Problems page of the admin of %s, at %s. Nothing is wrong.

                When something goes wrong on the server of the shop, an email like this one tells you what, and where. \
                Please make sure it does not land among the spam.
                """.formatted(shop, when(now)));
        owners.emails().forEach(email -> outbox.toStaff(email, PURPOSE, mail.subject(), mail.body()));
        return jdbc.sql("update problem set told_at = :now, told_times = times where key = :key returning " + COLUMNS)
                .param("now", at(now)).param("key", test.key())
                .query(Watch::problem)
                .single();
    }

    /** Looks at the disk next only this long after "at": the tests do not depend on the disk of the computer. */
    void diskLookedAt(Instant at) {
        diskLooked = at;
    }

    /** What the watch looks at by itself: the texts and emails that wait, and the disk. */
    private List<Noticed> checks(Instant now) {
        var found = new ArrayList<Noticed>();
        try {
            for (var oldest : outbox.oldestWaiting()) {
                if (oldest.since().isBefore(now.minus(TEXTS_WAIT))) {
                    var what = oldest.channel().equals("sms") ? "Texts" : "Emails";
                    found.add(Noticed.check(what + " wait more than 10 minutes to be sent", "Sending texts and emails",
                            "The oldest has waited since " + when(oldest.since()) + ". The page Texts and emails of"
                                    + " the admin says what went wrong the last time it was tried.", now));
                }
            }
        } catch (RuntimeException e) {
            log.warn("The watch could not look at the outbox: {}", e.getClass().getName());
        }
        try {
            codes.busy().ifPresent(sent -> found.add(Noticed.check("Many codes were asked for in the last hour",
                    "Codes by text and email", sent + " codes went out in the hour before " + when(now) + ". From "
                            + Codes.BUSY + " in an hour, a code only goes to a network that asked for none in the hour,"
                            + " and a sign-in code only to a number that has an account; at " + Codes.IN_ALL + ", none"
                            + " go until the hour is over. Many shoppers may have come at once, but more likely"
                            + " someone asks for codes on purpose: tell whoever looks after the server.", now)));
        } catch (RuntimeException e) {
            log.warn("The watch could not count the codes: {}", e.getClass().getName());
        }
        if (diskLooked == null || !now.isBefore(diskLooked.plus(DISK_EVERY))) {
            diskLooked = now;
            disk(now).ifPresent(found::add);
        }
        return found;
    }

    /** The disk of the photos and films, when it is almost full. */
    private Optional<Noticed> disk(Instant now) {
        try {
            var folder = disk;
            while (folder != null && !Files.exists(folder)) {
                folder = folder.getParent();
            }
            if (folder == null) {
                return Optional.empty();
            }
            var store = Files.getFileStore(folder);
            return full(store.getUsableSpace(), store.getTotalSpace(), now);
        } catch (IOException | RuntimeException e) {
            log.warn("The watch could not look at the disk: {}", e.getClass().getName());
        }
        return Optional.empty();
    }

    /** Whether a disk with this much room free, of so much, is almost full: less than 5 GB, or a tenth of it. */
    static Optional<Noticed> full(long free, long total, Instant now) {
        if (total <= 0 || free >= DISK_LEAST && free >= total / 10) {
            return Optional.empty();
        }
        return Optional.of(Noticed.check("The disk is almost full", "The disk of the server", gigabytes(free) + " of "
                + gigabytes(total) + " are free. The photos, the films and the database need room: please make room,"
                + " or move to a larger disk.", now));
    }

    /** The email about problems: what they are, and where, and then the details for whoever looks after the computer. */
    Mail mail(List<Problem> due) {
        var shop = settings.shopName();
        var body = new StringBuilder("Hello,\n\n")
                .append(due.size() == 1 ? "Something is wrong on the server of " + shop + ":\n"
                        : due.size() + " things are wrong on the server of " + shop + ":\n");
        var listed = due.subList(0, Math.min(due.size(), LISTED));
        for (var i = 0; i < listed.size(); i++) {
            var p = listed.get(i);
            body.append("\n").append(i + 1).append(". ").append(p.what())
                    .append("\n   Where: ").append(p.place())
                    .append("\n   ").append(times(p)).append("\n");
        }
        if (due.size() > LISTED) {
            body.append("\nAnd ").append(due.size() - LISTED).append(" more: see the Problems page of the admin.\n");
        }
        body.append("""

                Please send this email to whoever looks after the computer of the shop: the details below are for \
                them. When a problem is dealt with, mark it so on the Problems page of the admin; if it happens again \
                after that, you hear of it again.
                """);
        body.append("\nDetails\n");
        for (var i = 0; i < listed.size(); i++) {
            var p = listed.get(i);
            var sample = p.kind() == Kind.PAGE ? pageDetails(p.sample()) : p.sample();
            body.append("\n").append(i + 1).append(". ")
                    .append(sample.length() <= DETAILS ? sample : sample.substring(0, DETAILS - 1) + "…")
                    .append("\n");
        }
        body.append("\nNothing in this email is about a shopper. It goes to the owners of the shop only.\n");
        var subject = shop + (due.size() == 1 ? ": a problem on the server" : ": " + due.size() + " problems on the server");
        return new Mail(subject, body.toString());
    }

    /**
     * The details of a failure in a page, for the email: only the places in the files of the shop. Its words came from
     * a browser, which anyone may use, so they are only on the Problems page.
     */
    private static String pageDetails(String sample) {
        var places = sample.lines().filter(Noticed::position).toList();
        return "What the page said is on the Problems page of the admin."
                + (places.isEmpty() ? "" : "\n" + String.join("\n", places));
    }

    private static String times(Problem p) {
        return switch (p.kind()) {
            case CHECK -> "Noticed at " + when(p.lastAt()) + ".";
            case TEST -> "Asked for at " + when(p.lastAt()) + ".";
            case FAILURE, SLOW, PAGE -> p.times() == 1 ? "Happened once, at " + when(p.lastAt()) + "."
                    : "Happened " + p.times() + " times, the last time at " + when(p.lastAt()) + ".";
        };
    }

    /** Such as "3:20 pm on Friday 4 December", in India. */
    static String when(Instant at) {
        return WHEN.format(at.atZone(INDIA));
    }

    private static String gigabytes(long bytes) {
        return String.format(Locale.ENGLISH, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private static String name(Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }

    private static OffsetDateTime at(Instant at) {
        return OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static @Nullable Instant nullable(ResultSet rs, int column) throws SQLException {
        var at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static @Nullable Instant nullable(ResultSet rs, String column) throws SQLException {
        var at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }

    private static Problem problem(ResultSet rs, int n) throws SQLException {
        return new Problem(rs.getLong("id"), Kind.valueOf(rs.getString("kind").toUpperCase(Locale.ROOT)),
                rs.getString("what"), rs.getString("place"), rs.getString("sample"), rs.getInt("times"),
                rs.getObject("first_at", OffsetDateTime.class).toInstant(),
                rs.getObject("last_at", OffsetDateTime.class).toInstant(), nullable(rs, "told_at"),
                nullable(rs, "done_at"));
    }
}
