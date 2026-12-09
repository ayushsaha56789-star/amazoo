package app.shop.coupon;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import app.shop.platform.Refused;
import app.shop.platform.Rupees;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coupons. A shopper types a code in the cart, and it takes money off the things of one order: a percent, up to an
 * amount if the shop likes, or an amount; never more than half of the things, and never the delivery. A coupon is used
 * by an order while the order holds it: while it waits for its code or its money and its time is not over, and from
 * when it is confirmed until it is delivered. An order that lapsed or was cancelled, and a parcel that came back, give
 * their use back. A coupon is never changed or deleted, only stopped: one code is one discount, for ever.
 */
@Service
public class Coupons {

    /** What the field says when a code cannot be one. */
    public static final String FORMAT = "A coupon code has 4 to 20 letters and digits.";

    /** What a refusal at "Place order" adds: the shopper may always order without the coupon. */
    public static final String WITHOUT = "Remove it from your cart to order without it.";

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH);
    private static final DateTimeFormatter DAY_AND_YEAR = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);
    private static final Pattern CODE = Pattern.compile("[A-Z0-9]{4,20}");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal NOTHING = BigDecimal.ZERO.setScale(2);
    /** The orders that hold their coupon now, as "o". */
    private static final String HOLDING = """
            (o.status in ('confirmed', 'packed', 'shipped', 'out', 'delivered')
             or (o.status = 'waiting' and o.until > now()))
            """;

    /**
     * A coupon. "percent" or "flat" says what it takes off, and "most" is what a percent takes off at most, if anything.
     * The things of an order cost at least "minItems". It works from "startsAt" until "endsAt", if that is said, and
     * until it is stopped; for "uses" orders in all, if that is said, and for one order of each mobile number when it
     * is "once".
     */
    public record Coupon(long id, String code, @Nullable Integer percent, @Nullable BigDecimal flat,
            @Nullable BigDecimal most, BigDecimal minItems, Instant startsAt, @Nullable Instant endsAt,
            @Nullable Integer uses, boolean once, @Nullable Instant stoppedAt, Instant madeAt) {}

    /**
     * What a coupon takes off things that cost so much, now: "off", or nothing, and "why" says why not; then it stays in
     * the cart and the shopper sees what to do.
     */
    public record Judged(Coupon coupon, BigDecimal off, @Nullable String why) {

        /** Whether it takes something off this order. */
        public boolean counts() {
            return why == null;
        }
    }

    /** A coupon to make, as a person of the shop who may change prices wrote it: see the admin website. */
    public record NewCoupon(String code, @Nullable Integer percent, @Nullable BigDecimal flat,
            @Nullable BigDecimal most, BigDecimal minItems, Instant startsAt, @Nullable Instant endsAt,
            @Nullable Integer uses, boolean once) {}

    /**
     * Where a coupon stands, for the admin website: "words" such as "On", "Starts on 10 December", "Used up", "Ended on
     * 31 December" or "Stopped on 12 December"; "on" when it takes something off now; "stoppable" while it was not
     * stopped and did not end, also before it starts and when it is used up, as an order that lapses gives a use back.
     */
    public record State(String words, boolean on, boolean stoppable) {}

    /** The orders that hold a coupon now: all of them, and those of one mobile number. */
    private record Counted(int all, int mine) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    Coupons(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** A code as a shopper may type it: spaces left out, and small letters made capitals. */
    public static String normal(String typed) {
        return typed.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    /** Whether a code can be one: 4 to 20 capital letters and digits. */
    public static boolean wellFormed(String code) {
        return CODE.matcher(code).matches();
    }

    /** The coupon of a code, as it is typed. */
    public Optional<Coupon> find(String typed) {
        var code = normal(typed);
        if (!wellFormed(code)) {
            return Optional.empty();
        }
        return jdbc.sql("select * from coupon where code = :code").param("code", code).query(Coupons::coupon).optional();
    }

    public Optional<Coupon> byId(long id) {
        return jdbc.sql("select * from coupon where id = :id").param("id", id).query(Coupons::coupon).optional();
    }

    /**
     * The coupon a shopper typed in the cart, when it can be used now: it is there, it started and did not end, it was
     * not stopped, and it was not used up. For a signed-in shopper ("phone" is their number), a coupon for one order of
     * each number that the number used already is refused too; a guest learns that at "Place order". A minimum the
     * things do not reach yet is not a reason: the cart says how much more it needs. The orders of the cart's "owner"
     * that wait do not count: placing again takes their place.
     */
    public Coupon usable(String typed, @Nullable String phone, @Nullable UUID owner) {
        var code = normal(typed);
        if (!wellFormed(code)) {
            throw new Refused("coupon", FORMAT);
        }
        var coupon = find(code).orElseThrow(
                () -> new Refused("coupon", "There is no coupon " + code + ". Please check the letters."));
        var closed = closed(coupon, clock.instant());
        if (closed != null) {
            throw new Refused("coupon", closed);
        }
        var counted = counted(coupon.code(), phone, owner);
        if (usedUp(coupon, counted)) {
            throw new Refused("coupon", usedUp(code));
        }
        if (phone != null && coupon.once() && counted.mine() > 0) {
            throw new Refused("coupon", "The coupon " + code
                    + " was used with your mobile number already: it is for one order of each number.");
        }
        return coupon;
    }

    /**
     * What the coupon of a cart, if it has one, takes off its things now. The orders of the cart's "owner" that wait do
     * not count: placing again takes their place.
     */
    public Optional<Judged> judge(@Nullable String code, BigDecimal items, @Nullable UUID owner) {
        return code == null ? Optional.empty() : find(code).map(c -> judge(c, items, owner));
    }

    /**
     * What a coupon takes off things that cost "items" now: a percent of them up to its most, or its amount, and at
     * most half of them; always whole rupees, rounded down, so that what is paid has no paise the coupon put there.
     * A coupon made with paise before the admin website took only whole rupees is rounded down the same way.
     */
    public Judged judge(Coupon coupon, BigDecimal items, @Nullable UUID owner) {
        var closed = closed(coupon, clock.instant());
        if (closed != null) {
            return new Judged(coupon, NOTHING, closed);
        }
        if (coupon.uses() != null && usedUp(coupon, counted(coupon.code(), null, owner))) {
            return new Judged(coupon, NOTHING, usedUp(coupon.code()));
        }
        if (items.signum() <= 0) {
            return new Judged(coupon, NOTHING, "Add things to your cart to use this coupon.");
        }
        if (items.compareTo(coupon.minItems()) < 0) {
            return new Judged(coupon, NOTHING,
                    "Add " + Rupees.of(coupon.minItems().subtract(items)) + " more to use this coupon.");
        }
        var percent = coupon.percent();
        var off = rupees(percent != null
                ? items.multiply(BigDecimal.valueOf(percent)).divide(HUNDRED)
                : Optional.ofNullable(coupon.flat()).orElse(NOTHING));
        var most = coupon.most();
        if (most != null && off.compareTo(rupees(most)) > 0) {
            off = rupees(most);
        }
        var half = rupees(items.divide(BigDecimal.TWO));
        if (off.compareTo(half) > 0) {
            off = half;
        }
        if (off.signum() <= 0) {
            return new Judged(coupon, NOTHING, "This coupon takes nothing off these things.");
        }
        return new Judged(coupon, off, null);
    }

    /**
     * An order with this coupon is placed now, for this mobile number: the coupon is used, once. It waits for an order
     * with the same coupon that is being placed at the same time, so that two shoppers never both get its last use.
     * Refused when it was stopped, ended or used up since the cart was priced, or when it is for one order of each
     * number and this one used it already. In the transaction of the order, after the orders of its cart that waited
     * made way for it.
     */
    @Transactional
    public void take(String code, String phone) {
        var coupon = jdbc.sql("select * from coupon where code = :code for update").param("code", code)
                .query(Coupons::coupon).optional()
                .orElseThrow(() -> new IllegalStateException("A cart with the coupon " + code + ", which is not there"));
        var closed = closed(coupon, clock.instant());
        if (closed != null) {
            throw new Refused("coupon", closed + " " + WITHOUT);
        }
        var counted = counted(code, phone, null);
        if (usedUp(coupon, counted)) {
            throw new Refused("coupon", usedUp(code) + " " + WITHOUT);
        }
        if (coupon.once() && counted.mine() > 0) {
            throw new Refused("coupon", "The coupon " + code
                    + " was used with this mobile number already: it is for one order of each number. " + WITHOUT);
        }
    }

    /**
     * What a coupon asks, in the words of the shop, such as "10% off, up to ₹200, when your things come to ₹999 or more,
     * until 31 December, one order of each mobile number". What it takes off is in whole rupees, as {@link #judge}
     * takes it off.
     */
    public String rules(Coupon coupon) {
        var today = LocalDate.now(clock.withZone(INDIA));
        var parts = new ArrayList<String>();
        var percent = coupon.percent();
        parts.add(percent != null ? percent + "% off"
                : Rupees.of(rupees(Optional.ofNullable(coupon.flat()).orElse(NOTHING))) + " off");
        var most = coupon.most();
        if (most != null) {
            parts.add("up to " + Rupees.of(rupees(most)));
        }
        if (coupon.minItems().signum() > 0) {
            parts.add("when your things come to " + Rupees.of(coupon.minItems()) + " or more");
        }
        var first = firstDay(coupon);
        if (first.isAfter(today)) {
            parts.add("from " + day(first, today));
        }
        var last = lastDay(coupon);
        if (last != null) {
            parts.add("until " + day(last, today));
        }
        var uses = coupon.uses();
        if (uses != null) {
            parts.add("for " + uses + (uses == 1 ? " order" : " orders") + " in all");
        }
        if (coupon.once()) {
            parts.add("one order of each mobile number");
        }
        return String.join(", ", parts);
    }

    /** Where a coupon stands now, when "used" orders hold it. */
    public State state(Coupon coupon, int used) {
        var now = clock.instant();
        var today = LocalDate.ofInstant(now, INDIA);
        var stopped = coupon.stoppedAt();
        if (stopped != null) {
            return new State("Stopped on " + day(LocalDate.ofInstant(stopped, INDIA), today), false, false);
        }
        var ends = coupon.endsAt();
        var last = lastDay(coupon);
        if (ends != null && last != null && !now.isBefore(ends)) {
            return new State("Ended on " + day(last, today), false, false);
        }
        if (now.isBefore(coupon.startsAt())) {
            return new State("Starts on " + day(firstDay(coupon), today), false, true);
        }
        var uses = coupon.uses();
        if (uses != null && used >= uses) {
            return new State("Used up", false, true);
        }
        return new State("On", true, true);
    }

    /** The day a coupon starts, in India. */
    public static LocalDate firstDay(Coupon coupon) {
        return LocalDate.ofInstant(coupon.startsAt(), INDIA);
    }

    /** The last day a coupon works, in India; none when it has no end. */
    public static @Nullable LocalDate lastDay(Coupon coupon) {
        var ends = coupon.endsAt();
        return ends == null ? null : LocalDate.ofInstant(ends.minusNanos(1), INDIA);
    }

    /** When a coupon that works on these days starts and ends: at midnight in India, or at once when it starts today. */
    public Instant startOf(LocalDate first) {
        var now = clock.instant();
        var midnight = first.atStartOfDay(INDIA).toInstant();
        return midnight.isAfter(now) ? midnight : now;
    }

    /** The moment after the last day of a coupon, in India. */
    public static Instant endOf(LocalDate last) {
        return last.plusDays(1).atStartOfDay(INDIA).toInstant();
    }

    /** Today, in India. */
    public LocalDate today() {
        return LocalDate.now(clock.withZone(INDIA));
    }

    /** All coupons, the newest first. */
    public List<Coupon> all() {
        return jdbc.sql("select * from coupon order by made_at desc, id desc").query(Coupons::coupon).list();
    }

    /** How many orders hold each coupon now, by its id; one that none holds is not there. */
    public Map<Long, Integer> used() {
        var used = new HashMap<Long, Integer>();
        jdbc.sql("select c.id, count(*) as used from coupon c join orders o on o.coupon = c.code where " + HOLDING
                + " group by c.id")
                .query(rs -> {
                    used.put(rs.getLong("id"), rs.getInt("used"));
                });
        return used;
    }

    /** Makes a coupon; none when there was a coupon with its code already, as one code is one discount for ever. */
    @Transactional
    public Optional<Coupon> make(NewCoupon c) {
        return jdbc.sql("""
                insert into coupon (code, percent, flat, most, min_items, starts_at, ends_at, uses, once)
                values (:code, :percent, :flat, :most, :min, :starts, :ends, :uses, :once)
                on conflict (code) do nothing
                returning *
                """)
                .param("code", c.code())
                .param("percent", c.percent())
                .param("flat", c.flat())
                .param("most", c.most())
                .param("min", c.minItems())
                .param("starts", Timestamp.from(c.startsAt()))
                .param("ends", c.endsAt() == null ? null : Timestamp.from(c.endsAt()))
                .param("uses", c.uses())
                .param("once", c.once())
                .query(Coupons::coupon)
                .optional();
    }

    /** Stops a coupon now: it takes nothing off any more, also in the carts that have it. Says whether it was on. */
    @Transactional
    public boolean stop(long id) {
        return jdbc.sql("update coupon set stopped_at = now() where id = :id and stopped_at is null").param("id", id)
                .update() == 1;
    }

    /**
     * Shares a discount out over things that cost "sums", by what they cost, to the paisa: the shares add up to it. A
     * paisa that is left goes to the thing with the largest part of one, and to the first of them when two have as much.
     */
    public static List<BigDecimal> share(List<BigDecimal> sums, BigDecimal off) {
        var paise = sums.stream().map(s -> s.setScale(2, RoundingMode.UNNECESSARY).unscaledValue()).toList();
        var whole = paise.stream().reduce(BigInteger.ZERO, BigInteger::add);
        var wanted = off.setScale(2, RoundingMode.UNNECESSARY).unscaledValue();
        if (wanted.signum() < 0 || wanted.compareTo(whole) > 0) {
            throw new IllegalArgumentException("A discount of " + off + " on things of " + whole + " paise");
        }
        var shares = new BigInteger[paise.size()];
        var rests = new BigInteger[paise.size()];
        var given = BigInteger.ZERO;
        for (int i = 0; i < shares.length; i++) {
            var parts = whole.signum() == 0 ? new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO }
                    : wanted.multiply(paise.get(i)).divideAndRemainder(whole);
            shares[i] = parts[0];
            rests[i] = parts[1];
            given = given.add(parts[0]);
        }
        Comparator<Integer> largestPart = (a, b) -> {
            int c = rests[b].compareTo(rests[a]);
            return c != 0 ? c : Integer.compare(a, b);
        };
        var order = IntStream.range(0, shares.length).boxed().sorted(largestPart).toList();
        int left = wanted.subtract(given).intValueExact();
        for (int k = 0; k < left; k++) {
            int i = order.get(k);
            shares[i] = shares[i].add(BigInteger.ONE);
        }
        return Arrays.stream(shares).map(s -> new BigDecimal(s, 2)).toList();
    }

    /** Why a coupon cannot be used at this moment, whatever the order: stopped, ended or not started; else null. */
    private static @Nullable String closed(Coupon coupon, Instant now) {
        var code = coupon.code();
        var today = LocalDate.ofInstant(now, INDIA);
        if (coupon.stoppedAt() != null) {
            return "The coupon " + code + " is not given any more.";
        }
        var ends = coupon.endsAt();
        var last = lastDay(coupon);
        if (ends != null && last != null && !now.isBefore(ends)) {
            return "The coupon " + code + " ended on " + day(last, today) + ".";
        }
        if (now.isBefore(coupon.startsAt())) {
            return "The coupon " + code + " starts on " + day(firstDay(coupon), today) + ".";
        }
        return null;
    }

    /** An amount in whole rupees, rounded down, such as 129.00 for 129.90. */
    private static BigDecimal rupees(BigDecimal amount) {
        return amount.setScale(0, RoundingMode.DOWN).setScale(2);
    }

    private static boolean usedUp(Coupon coupon, Counted counted) {
        var uses = coupon.uses();
        return uses != null && counted.all() >= uses;
    }

    private static String usedUp(String code) {
        return "The coupon " + code + " was used as many times as it may be.";
    }

    /** The orders that hold a coupon now; those of "owner" that wait do not count, when it is said. */
    private Counted counted(String code, @Nullable String phone, @Nullable UUID owner) {
        var sql = jdbc.sql("select count(*) as all_orders, count(*) filter (where o.phone = :phone) as mine from orders o"
                + " where o.coupon = :code and " + HOLDING
                + (owner == null ? "" : " and not (o.status = 'waiting' and o.owner = :owner)"))
                .param("code", code)
                .param("phone", phone == null ? "" : phone);
        return (owner == null ? sql : sql.param("owner", owner))
                .query((rs, n) -> new Counted(rs.getInt("all_orders"), rs.getInt("mine")))
                .single();
    }

    /** "31 December", with the year when it is not this year's. */
    private static String day(LocalDate day, LocalDate today) {
        return (day.getYear() == today.getYear() ? DAY : DAY_AND_YEAR).format(day);
    }

    private static Coupon coupon(ResultSet rs, int n) throws SQLException {
        return new Coupon(rs.getLong("id"), rs.getString("code"), rs.getObject("percent", Integer.class),
                rs.getBigDecimal("flat"), rs.getBigDecimal("most"), rs.getBigDecimal("min_items"),
                rs.getTimestamp("starts_at").toInstant(), instant(rs, "ends_at"), rs.getObject("uses", Integer.class),
                rs.getBoolean("once"), instant(rs, "stopped_at"), rs.getTimestamp("made_at").toInstant());
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
