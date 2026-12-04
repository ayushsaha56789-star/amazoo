package app.shop.customer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import app.shop.messages.Outbox;
import app.shop.messages.SmsText;
import app.shop.platform.Refused;
import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The six-digit codes that sign a shopper in, confirm an order, or confirm an email address. A code works for ten
 * minutes and for five tries, and using one ends all the others of that phone for the same thing. A sign-in code does
 * not confirm an order, nor the other way round; a code for an email address goes to that address and confirms only it.
 *
 * <p>Nobody can use the shop to flood a phone with texts, or to guess a code: each new code of a phone waits longer
 * than the one before, from half a minute to an hour, and after eight a phone gets no more that day. One network gets
 * fifty codes an hour and the whole shop five hundred, which also caps what the texts can cost.
 */
@Service
public class Codes {

    static final Duration GOOD_FOR = Duration.ofMinutes(10);
    static final int TRIES = 5;
    /** The wait after the first, the second, ... code of a phone that was not used. */
    static final List<Duration> WAITS = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1), Duration.ofMinutes(2),
            Duration.ofMinutes(5), Duration.ofMinutes(10), Duration.ofMinutes(30), Duration.ofHours(1));
    static final int MOST_A_DAY = 8;
    static final int FROM_ONE_PLACE = 50;
    static final int IN_ALL = 500;

    private static final Pattern GROUP = Pattern.compile("[0-9a-f]{1,4}");

    /** A code is on its way. Another can be asked for after "again". */
    public record Sent(Phone phone, Duration again) {}

    /** What a code is for. Each counts its own waits. A code for a phone goes in a text of the list of texts. */
    private enum Purpose {
        SIGN_IN("sign-in", SmsText.SIGN_IN_CODE),
        ORDER("order", SmsText.ORDER_CODE),
        EMAIL("email", null);

        private final String kept;
        private final @Nullable SmsText text;

        Purpose(String kept, @Nullable SmsText text) {
            this.kept = kept;
            this.text = text;
        }
    }

    /** The codes of one phone that were not used: how many, the first and the latest, and the time now. */
    private record Unused(int codes, @Nullable Instant first, @Nullable Instant latest, Instant now) {}

    private record Live(long id, String hash, int tries) {}

    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final Settings settings;
    /** Mixed into an address before it is hashed, so that the hashes kept cannot be turned back into addresses. */
    private final String pepper = Tokens.token();

    Codes(JdbcClient jdbc, Outbox outbox, Settings settings) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.settings = settings;
    }

    /** Texts a new sign-in code to the phone. "address" is where the request came from. */
    @Transactional
    public Sent send(Phone phone, String address) {
        return send(phone, address, Purpose.SIGN_IN, false, null);
    }

    /**
     * Texts a code that confirms an order. While another may not be sent yet, none is, and the last one is to be used:
     * an order that is sent twice, or placed again at once, gets one text.
     */
    @Transactional
    public Sent sendForOrder(Phone phone, String address) {
        return send(phone, address, Purpose.ORDER, true, null);
    }

    /**
     * Emails a code to an address the account of the phone wants to add, as {@link #send(Phone, String)} texts one. The
     * waits are those of the phone, so nobody can use the shop to flood a mailbox either.
     */
    @Transactional
    public Sent sendForEmail(Phone phone, String email, String address) {
        return send(phone, address, Purpose.EMAIL, false, email);
    }

    /**
     * Checks a sign-in code that was typed in. A right one is used up, together with every other sign-in code of the
     * phone; a wrong one counts as a try of each code that still works, and the tries stay counted although the answer
     * is no.
     */
    @Transactional(noRollbackFor = Refused.class)
    public void use(Phone phone, @Nullable String code) {
        use(phone, code, Purpose.SIGN_IN, null);
    }

    /** Checks a code that confirms an order, as {@link #use(Phone, String)} checks a sign-in code. */
    @Transactional(noRollbackFor = Refused.class)
    public void useForOrder(Phone phone, @Nullable String code) {
        use(phone, code, Purpose.ORDER, null);
    }

    /** Checks a code that confirms an email address: only a code that was sent to that address is right. */
    @Transactional(noRollbackFor = Refused.class)
    public void useForEmail(Phone phone, String email, @Nullable String code) {
        use(phone, code, Purpose.EMAIL, email);
    }

    /** How long until another code to confirm an order can be sent to the phone. Nothing is sent. */
    @Transactional(readOnly = true)
    public Duration untilNextForOrder(Phone phone) {
        var unused = unused(phone, Purpose.ORDER);
        var wait = Duration.between(unused.now(), allowed(unused));
        return wait.isNegative() ? Duration.ZERO : wait;
    }

    /**
     * "quiet": while the wait is not over, nothing is sent and the wait is said, instead of a no. "email": where a code
     * for an email address goes.
     */
    private Sent send(Phone phone, String address, Purpose purpose, boolean quiet, @Nullable String email) {
        var box = email == null ? "phone" : "email";
        lock(phone);
        jdbc.sql("delete from phone_code where sent_at < now() - interval '1 day'").update();
        var unused = unused(phone, purpose);
        var now = unused.now();
        var allowed = allowed(unused);
        if (now.isBefore(allowed)) {
            if (quiet) {
                return new Sent(phone, Duration.between(now, allowed));
            }
            throw new Refused(box, "You can ask for a new code in " + words(Duration.between(now, allowed)) + ".");
        }

        var asker = asker(address);
        var lastHour = jdbc.sql("""
                select count(*) filter (where asker = :asker) as here, count(*) as everywhere
                from phone_code
                where sent_at > now() - interval '1 hour'
                """)
                .param("asker", asker)
                .query((rs, n) -> new int[] {rs.getInt("here"), rs.getInt("everywhere")})
                .single();
        // The laptop and the tests ask from the laptop itself. A real shop sees the addresses of its shoppers, as long
        // as the server in front of it passes them on; see the hosting part of the plan.
        if (lastHour[0] >= FROM_ONE_PLACE && !loopback(address)) {
            throw new Refused(box, "Many codes were asked for from your network. Please try again in an hour.");
        }
        if (lastHour[1] >= IN_ALL) {
            throw new Refused(box, "Codes cannot be sent right now. Please try again in a few minutes.");
        }

        var code = Tokens.code();
        jdbc.sql("""
                insert into phone_code (phone, purpose, hash, asker, sent_at, until)
                values (:phone, :purpose, :hash, :asker, now(), now() + make_interval(mins => :minutes))
                """)
                .param("phone", phone.number())
                .param("purpose", purpose.kept)
                .param("hash", hash(phone, email, code))
                .param("asker", asker)
                .param("minutes", (int) GOOD_FOR.toMinutes())
                .update();
        if (email == null) {
            outbox.text(phone.number(), Objects.requireNonNull(purpose.text).with("code", code));
        } else {
            var shop = settings.shopName();
            outbox.mail(phone.number(), email, purpose.kept, "Your " + shop + " code", code + " is your " + shop
                    + " code to confirm your email address. It works for " + GOOD_FOR.toMinutes()
                    + " minutes. Nobody from " + shop + " will ever ask you for it.\n\nThe address is added to your"
                    + " account only with this code. If you did not ask for it, nothing happens.");
        }

        int codes = unused.codes() + 1;
        var again = next(codes, whenever(unused.first(), now), now);
        return new Sent(phone, Duration.between(now, again));
    }

    private void use(Phone phone, @Nullable String code, Purpose purpose, @Nullable String email) {
        var typed = digits(code);
        if (typed.length() != 6) {
            throw new Refused("code", "The code has 6 digits.");
        }
        lock(phone);
        var live = jdbc.sql("""
                select id, hash, tries from phone_code
                where phone = :phone and purpose = :purpose and used_at is null and until > now() and tries < :tries
                """)
                .param("phone", phone.number())
                .param("purpose", purpose.kept)
                .param("tries", TRIES)
                .query((rs, n) -> new Live(rs.getLong("id"), rs.getString("hash"), rs.getInt("tries")))
                .list();
        if (live.isEmpty()) {
            throw new Refused("code", "This code does not work any more. Please ask for a new one.");
        }
        var given = hash(phone, email, typed).getBytes(StandardCharsets.US_ASCII);
        boolean right = false;
        for (var c : live) {
            // every code is compared, and in a time that does not depend on how much of it was right
            right |= MessageDigest.isEqual(given, c.hash().getBytes(StandardCharsets.US_ASCII));
        }
        if (right) {
            jdbc.sql("update phone_code set used_at = now() where phone = :phone and purpose = :purpose and used_at is null")
                    .param("phone", phone.number())
                    .param("purpose", purpose.kept)
                    .update();
            return;
        }
        jdbc.sql("update phone_code set tries = tries + 1 where id in (:ids)")
                .param("ids", live.stream().map(Live::id).toList())
                .update();
        int left = TRIES - 1 - live.stream().mapToInt(Live::tries).min().orElseThrow();
        throw new Refused("code", left > 0
                ? "That code is not right. " + left + (left == 1 ? " try" : " tries") + " left."
                : "That code is not right. Please ask for a new code.");
    }

    /** One phone at a time, so that two requests at once cannot both get past a limit or a try. */
    private void lock(Phone phone) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", "phone_code:" + phone.number())
                .query((rs, n) -> n)
                .single();
    }

    /** When a phone that has this many unused codes may have another. */
    /** The codes of one kind sent to a phone that were not used yet. */
    private Unused unused(Phone phone, Purpose purpose) {
        return jdbc.sql("""
                select count(*) as codes, min(sent_at) as first, max(sent_at) as latest, now() as now
                from phone_code
                where phone = :phone and purpose = :purpose and used_at is null and sent_at > now() - interval '1 day'
                """)
                .param("phone", phone.number())
                .param("purpose", purpose.kept)
                .query((rs, n) -> new Unused(rs.getInt("codes"), instant(rs, "first"), instant(rs, "latest"),
                        rs.getTimestamp("now").toInstant()))
                .single();
    }

    /** When another code may be sent: at once while none waits unused. */
    private static Instant allowed(Unused unused) {
        var now = unused.now();
        return unused.codes() == 0 ? now
                : next(unused.codes(), whenever(unused.first(), now), whenever(unused.latest(), now));
    }

    private static Instant next(int codes, Instant first, Instant latest) {
        return codes >= MOST_A_DAY ? first.plus(Duration.ofDays(1)) : latest.plus(WAITS.get(codes - 1));
    }

    /** A code for an email address is kept with the address, so that it confirms no other. */
    private static String hash(Phone phone, @Nullable String email, String code) {
        return Tokens.hash(phone.number() + ":" + (email == null ? "" : email + ":") + code);
    }

    /** Where a code was asked from, as a hash that cannot be read back. */
    String asker(String address) {
        return Tokens.hash(pepper + ":" + network(address));
    }

    /**
     * The network of an address. With IPv4 that is the address; with IPv6 a home or an office has many addresses that
     * share their first half, so it is that half. Read by hand, as a lookup could ask the internet about the address.
     */
    static String network(String address) {
        var a = address.strip().toLowerCase(Locale.ROOT);
        if (a.startsWith("[") && a.endsWith("]")) {
            a = a.substring(1, a.length() - 1);
        }
        int zone = a.indexOf('%');
        if (zone >= 0) {
            a = a.substring(0, zone);
        }
        if (a.indexOf(':') < 0) {
            return a;
        }
        var end = a.substring(a.lastIndexOf(':') + 1);
        if (end.contains(".")) {
            return end; // an IPv4 address written as IPv6, such as ::ffff:203.0.113.7
        }
        var halves = a.split("::", -1);
        if (halves.length > 2) {
            return a;
        }
        var groups = new ArrayList<String>(groups(halves[0]));
        var rest = halves.length == 2 ? groups(halves[1]) : List.<String>of();
        int missing = 8 - groups.size() - rest.size();
        if (halves.length == 2 ? missing < 1 : missing != 0) {
            return a;
        }
        for (int i = 0; i < missing; i++) {
            groups.add("0");
        }
        groups.addAll(rest);
        var half = new ArrayList<String>();
        for (var g : groups.subList(0, 4)) {
            if (!GROUP.matcher(g).matches()) {
                return a;
            }
            half.add(Integer.toHexString(Integer.parseInt(g, 16)));
        }
        return String.join(":", half) + "::/64";
    }

    private static List<String> groups(String part) {
        return part.isEmpty() ? List.of() : List.of(part.split(":", -1));
    }

    static boolean loopback(String address) {
        var a = address.strip().toLowerCase(Locale.ROOT);
        return a.startsWith("127.") || a.equals("::1") || a.equals("[::1]") || a.equals("0:0:0:0:0:0:0:1")
                || a.startsWith("::ffff:127.");
    }

    /** The digits of a code as typed, in any script, with spaces or dashes between them; "" for anything else. */
    static String digits(@Nullable String code) {
        var digits = new StringBuilder();
        for (int at = 0; code != null && at < code.length(); at = code.offsetByCodePoints(at, 1)) {
            int c = code.codePointAt(at);
            if (Character.isDigit(c)) {
                digits.append(Character.digit(c, 10));
            } else if (!Character.isWhitespace(c) && c != '-') {
                return "";
            }
        }
        return digits.toString();
    }

    /** A wait in words, rounded up: "30 seconds", "1 minute", "5 hours". */
    static String words(Duration wait) {
        long seconds = Math.max(1, (wait.toMillis() + 999) / 1000);
        if (seconds < 60) {
            return count(seconds, "second");
        }
        long minutes = (seconds + 59) / 60;
        if (minutes < 60) {
            return count(minutes, "minute");
        }
        return count((minutes + 59) / 60, "hour");
    }

    private static String count(long n, String unit) {
        return n + " " + unit + (n == 1 ? "" : "s");
    }

    private static @Nullable Instant instant(ResultSet rs, String column) throws SQLException {
        var t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }

    private static Instant whenever(@Nullable Instant at, Instant otherwise) {
        return at == null ? otherwise : at;
    }
}
