package app.shop.complaints;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import app.shop.messages.Outbox;
import app.shop.messages.SmsText;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The complaints of shoppers and the answers of the shop. Each step that a shopper should know of is texted to them:
 * the complaint itself, with its number, every answer, and its close. A text says where to read it, not what was
 * written. The email that goes with it, when the account has a confirmed email address, carries a copy of what was
 * written, so that the shopper keeps one at once.
 */
@Service
public class Complaints {

    /** The most letters of one message. */
    public static final int LONGEST = 2000;

    /** How many complaints a shopper may make in a day, and how often write to one: enough for any trouble. */
    static final int A_DAY = 5;
    static final int WRITINGS_A_DAY = 20;

    private static final int LISTED = 50;
    private static final int FIRST = 160;
    private static final String MISSING = "There is no complaint with this number.";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH);

    /** What a complaint is about. */
    public enum About {
        DELIVERY, PRODUCT, RETURN, MONEY, OTHER;

        String code() {
            return name().toLowerCase(Locale.ROOT);
        }

        static About of(String code) {
            return valueOf(code.toUpperCase(Locale.ROOT));
        }
    }

    /** Where a complaint is: no person answered it yet, a person did, or the shop closed it saying what was done. */
    public enum Progress {
        NEW, ANSWERED, CLOSED
    }

    /** Words of the shopper, or of the shop: then "by" is who of the staff wrote them. */
    public record Message(boolean fromShop, @Nullable String by, String body, Instant at) {}

    /**
     * One complaint. "first" is the start of what the shopper wrote; "waiting" says that the shopper wrote last, and
     * nobody of the shop answered that yet. The messages are only there when one complaint is asked for.
     */
    public record Complaint(long id, int number, long customer, String phone, @Nullable Long order, About about,
            Instant madeAt, Instant answerBy, Instant resolveBy, @Nullable Instant answeredAt,
            @Nullable Instant closedAt, @Nullable String closedBy, boolean waiting, String first,
            List<Message> messages) {

        public String shown() {
            return Complaints.shown(number);
        }

        public Progress state() {
            return closedAt != null ? Progress.CLOSED : answeredAt != null ? Progress.ANSWERED : Progress.NEW;
        }

        /** The next deadline of the shop: the first answer until a person gave it, then the resolution. */
        public @Nullable Instant due() {
            return closedAt != null ? null : answeredAt == null ? answerBy : resolveBy;
        }

        public boolean late(Instant now) {
            var due = due();
            return due != null && now.isAfter(due);
        }
    }

    /** A page of the list, and how many complaints are open, and late, of all. */
    public record Listed(List<Complaint> complaints, int total, int open, int late) {}

    /** A complaint after a step, and whether the step changed it: a second press of Close changes nothing. */
    public record Moved(Complaint complaint, boolean moved) {}

    private final JdbcClient jdbc;
    private final Outbox outbox;

    Complaints(JdbcClient jdbc, Outbox outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    /** As people read and say it: C-123456. */
    public static String shown(int number) {
        return "C-" + number;
    }

    /** A number as it may be typed: C-123456, c 123456 or 123456; empty when it cannot be one. */
    public static Optional<Integer> number(String typed) {
        var digits = typed.strip().toUpperCase(Locale.ROOT).replaceFirst("^C", "").replaceAll("[\\s-]", "");
        return digits.matches("[1-9][0-9]{5}") ? Optional.of(Integer.parseInt(digits)) : Optional.empty();
    }

    /** What a complaint can be about, as the API says it. */
    public static About about(@Nullable String code) {
        try {
            return About.of(Objects.requireNonNull(code));
        } catch (RuntimeException e) {
            throw new Refused("about", "Please choose what it is about.");
        }
    }

    /**
     * A shopper's complaint, about one of their orders or none. A text confirms it at once, with its number and the day
     * it is resolved by.
     */
    @Transactional
    public Complaint make(long customer, About about, @Nullable Long orderNumber, @Nullable String words) {
        var body = words(words, "Please write what happened.");
        int today = jdbc.sql("""
                select count(*) from complaint where customer_id = :c and made_at > now() - interval '1 day'
                """)
                .param("c", customer)
                .query(Integer.class)
                .single();
        if (today >= A_DAY) {
            throw new Refused("words", "You made " + A_DAY + " complaints today. Please add what is new to one of"
                    + " them, or call us.");
        }
        Long order = null;
        if (orderNumber != null) {
            order = jdbc.sql("select id from orders where number = :n and customer_id = :c"
                    + " and confirmed_at is not null")
                    .param("n", orderNumber)
                    .param("c", customer)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new Refused("order", "Please choose one of your orders, or none."));
        }
        long id = jdbc.sql("""
                insert into complaint (number, customer_id, order_id, about, answer_by, resolve_by)
                values (:number, :c, :order, :about, now() + interval '48 hours', now() + interval '1 month')
                returning id
                """)
                .param("number", freshNumber())
                .param("c", customer)
                .param("order", order)
                .param("about", about.code())
                .query(Long.class)
                .single();
        add(id, null, body);
        var made = withId(id);
        tell(made, SmsText.COMPLAINT_MADE.with("complaint", made.shown(), "day",
                DAY.format(made.resolveBy().atZone(INDIA))), "What you wrote:\n" + body);
        return made;
    }

    /** The complaints of a shopper, newest first, without their messages. */
    public List<Complaint> ofCustomer(long customer) {
        return jdbc.sql(SELECT + " where c.customer_id = :c order by c.made_at desc, c.id desc limit :most")
                .param("c", customer)
                .param("most", LISTED)
                .query((rs, n) -> complaint(rs, List.of()))
                .list();
    }

    /** A complaint of this shopper, with everything that was written. */
    public Optional<Complaint> mine(long customer, int number) {
        return withNumber(number).filter(c -> c.customer() == customer);
    }

    /** Every complaint of a shopper, oldest first, with everything that was written: for the copy of their data. */
    public List<Complaint> everyOf(long customer) {
        return jdbc.sql("select id from complaint where customer_id = :c order by made_at, id")
                .param("c", customer)
                .query(Long.class)
                .list()
                .stream()
                .map(this::withId)
                .toList();
    }

    /** Whether a complaint of a shopper is not closed yet. */
    public boolean open(long customer) {
        return jdbc.sql("select exists (select 1 from complaint where customer_id = :c and closed_at is null)")
                .param("c", customer)
                .query(Boolean.class)
                .single();
    }

    /** The shopper writes to their complaint, while it is open. Nobody is texted: the staff see it in their list. */
    @Transactional
    public Complaint write(long customer, int number, @Nullable String words) {
        var body = words(words, "Please write what you would like to add.");
        var c = locked(number).filter(found -> found.customer() == customer).orElseThrow(() -> new NotFound(MISSING));
        if (c.closedAt() != null) {
            throw new Refused("words", "This complaint is closed. When something is still wrong, please make a new"
                    + " one.");
        }
        int today = jdbc.sql("""
                select count(*) from complaint_message
                where complaint_id = :id and staff_id is null and written_at > now() - interval '1 day'
                """)
                .param("id", c.id())
                .query(Integer.class)
                .single();
        if (today >= WRITINGS_A_DAY) {
            throw new Refused("words", "You wrote to this complaint " + WRITINGS_A_DAY + " times today. Please call"
                    + " us, or write again tomorrow.");
        }
        add(c.id(), null, body);
        return withId(c.id());
    }

    /**
     * Open ones with the nearest deadline first, or closed ones, the last closed first. "words" looks for the number of
     * a complaint or of an order, or for a phone number.
     */
    public Listed listed(boolean closed, String words, int skip, int take) {
        var digits = words.replaceAll("[^0-9]", "");
        var where = (closed ? " where c.closed_at is not null" : " where c.closed_at is null")
                + (words.isBlank() ? "" : " and (c.number = :complaint or o.number = :order or k.phone = :phone)");
        var order = closed ? " order by c.closed_at desc, c.id desc" : " order by " + DUE + ", c.id";
        var complaint = number(words).orElse(0);
        long orderNumber = digits.matches("[1-9][0-9]{8}") ? Long.parseLong(digits) : 0;
        var phone = digits.length() >= 10 ? "+91" + digits.substring(digits.length() - 10) : "";
        var found = jdbc.sql(SELECT + where + order + " limit :take offset :skip")
                .param("complaint", complaint)
                .param("order", orderNumber)
                .param("phone", phone)
                .param("take", take)
                .param("skip", skip)
                .query((rs, n) -> complaint(rs, List.of()))
                .list();
        int total = jdbc.sql("""
                select count(*) from complaint c
                join customer k on k.id = c.customer_id
                left join orders o on o.id = c.order_id
                """ + where)
                .param("complaint", complaint)
                .param("order", orderNumber)
                .param("phone", phone)
                .query(Integer.class)
                .single();
        record Counts(int open, int late) {}
        var counts = jdbc.sql("select count(*) as open, count(*) filter (where now() > " + DUE + ") as late"
                + " from complaint c where c.closed_at is null")
                .query((rs, n) -> new Counts(rs.getInt("open"), rs.getInt("late")))
                .single();
        return new Listed(found, total, counts.open(), counts.late());
    }

    /** One complaint, with everything that was written and who of the staff wrote it. */
    public Optional<Complaint> withNumber(int number) {
        return jdbc.sql(SELECT + " where c.number = :n")
                .param("n", number)
                .query((rs, n) -> rs.getLong("id"))
                .optional()
                .map(this::withId);
    }

    /** A person of the shop answers. The first answer is the one the 48 hours are for; each one is texted. */
    @Transactional
    public Complaint answer(int number, long staff, @Nullable String words) {
        var body = words(words, "Please write the answer.");
        var c = locked(number).orElseThrow(() -> new NotFound(MISSING));
        if (c.closedAt() != null) {
            throw new Refused("words", "This complaint is closed already.");
        }
        add(c.id(), staff, body);
        jdbc.sql("update complaint set answered_at = coalesce(answered_at, now()) where id = :id")
                .param("id", c.id())
                .update();
        var answered = withId(c.id());
        tell(answered, SmsText.COMPLAINT_ANSWERED.with("complaint", answered.shown()), "Our answer:\n" + body);
        return answered;
    }

    /** The shop closes a complaint, saying what was done; that answers it too. Pressed twice, it is closed once. */
    @Transactional
    public Moved close(int number, long staff, @Nullable String words) {
        var c = locked(number).orElseThrow(() -> new NotFound(MISSING));
        if (c.closedAt() != null) {
            return new Moved(c, false);
        }
        var body = words(words, "Please write what was done, for the shopper.");
        add(c.id(), staff, body);
        jdbc.sql("""
                update complaint set answered_at = coalesce(answered_at, now()), closed_at = now(), closed_by = :staff
                where id = :id
                """)
                .param("staff", staff)
                .param("id", c.id())
                .update();
        var closed = withId(c.id());
        tell(closed, SmsText.COMPLAINT_RESOLVED.with("complaint", closed.shown()), "What we did:\n" + body);
        return new Moved(closed, true);
    }

    /** The next deadline of an open complaint, in SQL. */
    private static final String DUE = "case when c.answered_at is null then c.answer_by else c.resolve_by end";

    private static final String SELECT = """
            select c.*, k.phone, o.number as order_number, s.name as closed_by_name,
                   coalesce((select m.staff_id is null from complaint_message m
                             where m.complaint_id = c.id order by m.id desc limit 1), false) as last_from_shopper,
                   coalesce((select left(m.body, %d) from complaint_message m
                             where m.complaint_id = c.id order by m.id limit 1), '') as first
            from complaint c
            join customer k on k.id = c.customer_id
            left join orders o on o.id = c.order_id
            left join staff s on s.id = c.closed_by
            """.formatted(FIRST);

    private Complaint withId(long id) {
        var messages = jdbc.sql("""
                select m.staff_id is not null as from_shop, s.name, m.body, m.written_at
                from complaint_message m
                left join staff s on s.id = m.staff_id
                where m.complaint_id = :id
                order by m.id
                """)
                .param("id", id)
                .query((rs, n) -> new Message(rs.getBoolean("from_shop"), rs.getString("name"), rs.getString("body"),
                        Objects.requireNonNull(instant(rs, "written_at"))))
                .list();
        return jdbc.sql(SELECT + " where c.id = :id")
                .param("id", id)
                .query((rs, n) -> complaint(rs, messages))
                .single();
    }

    /** A complaint that no one else changes until this transaction ends. */
    private Optional<Complaint> locked(int number) {
        return jdbc.sql("select id from complaint where number = :n for update")
                .param("n", number)
                .query(Long.class)
                .optional()
                .map(this::withId);
    }

    private void add(long complaint, @Nullable Long staff, String body) {
        jdbc.sql("insert into complaint_message (complaint_id, staff_id, body) values (:c, :staff, :body)")
                .param("c", complaint)
                .param("staff", staff)
                .param("body", body)
                .update();
    }

    /** What a person wrote, with its lines kept, without spaces around them, and at most one empty line between. */
    private static String words(@Nullable String text, String empty) {
        var lines = (text == null ? "" : text).strip().replace("\r\n", "\n").replace('\r', '\n').lines()
                .map(String::strip).toList();
        var body = String.join("\n", lines).replaceAll("\n{3,}", "\n\n");
        if (body.isEmpty()) {
            throw new Refused("words", empty);
        }
        if (body.length() > LONGEST) {
            throw new Refused("words", "Please keep this under " + String.format(Locale.ENGLISH, "%,d", LONGEST)
                    + " letters: it has " + String.format(Locale.ENGLISH, "%,d", body.length()) + ".");
        }
        return body;
    }

    private int freshNumber() {
        while (true) {
            int number = ThreadLocalRandom.current().nextInt(100_000, 1_000_000);
            boolean taken = jdbc.sql("select exists (select 1 from complaint where number = :n)")
                    .param("n", number)
                    .query(Boolean.class)
                    .single();
            if (!taken) {
                return number;
            }
        }
    }

    /** Texts the shopper, and emails them too, with "copy" after the words, when they have an email address. */
    private void tell(Complaint c, SmsText.Filled text, String copy) {
        outbox.tell(c.phone(), "Your complaint " + c.shown(), text, copy);
    }

    private static Complaint complaint(ResultSet rs, List<Message> messages) throws SQLException {
        var closedAt = instant(rs, "closed_at");
        return new Complaint(rs.getLong("id"), rs.getInt("number"), rs.getLong("customer_id"), rs.getString("phone"),
                rs.getObject("order_number", Long.class), About.of(rs.getString("about")),
                Objects.requireNonNull(instant(rs, "made_at")), Objects.requireNonNull(instant(rs, "answer_by")),
                Objects.requireNonNull(instant(rs, "resolve_by")), instant(rs, "answered_at"), closedAt,
                rs.getString("closed_by_name"), closedAt == null && rs.getBoolean("last_from_shopper"),
                rs.getString("first"), messages);
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
