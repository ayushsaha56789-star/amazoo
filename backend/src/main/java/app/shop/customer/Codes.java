package app.shop.customer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

import app.shop.messages.Outbox;
import app.shop.messages.SmsText;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.ServerSecrets;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The six-digit codes that sign a shopper in, confirm an order, or confirm an email address. A code works for ten
 * minutes and for five tries, and using one ends all the others of that phone for the same thing. A sign-in code does
 * not confirm an order, nor the other way round; a code for an email address goes to that address and confirms only it.
 *
 * <p>Nobody can use the shop to flood a phone or a mailbox, or to guess a code: each new code of a phone waits longer
 * than the one before, from half a minute to an hour, and a phone gets eight of each kind a day, used or not. A mailbox
 * gets three a day, whichever accounts asked and however its address is written (see {@link #mailbox}). One network
 * gets fifty codes an hour, and the networks around it together a hundred and fifty. The whole shop sends at most five
 * hundred an hour, which also caps what the texts can cost; once four hundred went in an hour, the rest are kept for
 * shoppers who did not ask yet: a code only goes to a network that asked for none that hour, and a sign-in code only to
 * a number that has an account. A no then counts against its network as a code would, so that nobody can find out,
 * number after number, which numbers have an account. The owners hear of it (see {@link #busy()}).
 *
 * <p>The laptop that runs the shop asks from itself as often as its tests need, and none of these limits counts what
 * it asks for (shop.laptop.unlimited). A live shop knows no such exception.
 */
@Service
public class Codes {

    static final Duration GOOD_FOR = Duration.ofMinutes(10);
    static final int TRIES = 5;
    /** The wait after the first, the second, ... code of a phone that was not used. */
    static final List<Duration> WAITS = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1), Duration.ofMinutes(2),
            Duration.ofMinutes(5), Duration.ofMinutes(10), Duration.ofMinutes(30), Duration.ofHours(1));
    static final int MOST_A_DAY = 8;
    static final int TO_ONE_ADDRESS = 3;
    static final int FROM_ONE_PLACE = 50;
    static final int FROM_AROUND = 150;
    /** From this many codes in an hour on, the rest are kept for shoppers who did not ask yet. */
    public static final int BUSY = 400;
    /** The most codes the shop sends in an hour. */
    public static final int IN_ALL = 500;

    static final String FROM_YOUR_NETWORK = "Many codes were asked for from your network. Please try again in an hour.";
    static final String NOT_NOW = "Codes cannot be sent right now. Please try again in a few minutes.";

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

    /**
     * The codes of one kind a phone got in the last day: how many, the first of them, how many were not used, the
     * latest of those, and the time now.
     */
    private record Recent(int codes, @Nullable Instant first, int unused, @Nullable Instant latest, Instant now) {}

    /** The codes of the last hour: from the network of a request, from the networks around it, and in all. */
    private record Hour(int here, int around, int everywhere) {}

    private record Live(long id, String hash, int tries) {}

    private final JdbcClient jdbc;
    private final Outbox outbox;
    private final Settings settings;
    private final Networks networks;
    /** The secret of the hashes of the mailboxes that codes went to. */
    private final String mailboxes;

    Codes(JdbcClient jdbc, Outbox outbox, Settings settings, Networks networks, ServerSecrets secrets) {
        this.jdbc = jdbc;
        this.outbox = outbox;
        this.settings = settings;
        this.networks = networks;
        this.mailboxes = secrets.secret("emails");
    }

    /**
     * Texts a new sign-in code to the phone. "address" is where the request came from. A no while the shop is busy
     * stays counted against it (see {@link #busy()}).
     */
    @Transactional(noRollbackFor = Refused.class)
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
     * waits are those of the phone, and the address gets three codes a day, so nobody can use the shop to flood a
     * mailbox either.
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
        var recent = recent(phone, Purpose.ORDER);
        var wait = Duration.between(recent.now(), allowed(recent));
        return wait.isNegative() ? Duration.ZERO : wait;
    }

    /**
     * How many codes went in the last hour, when it is so many ({@link #BUSY}) that the rest are kept for shoppers who
     * did not ask yet. Many people may have come at once; more likely someone asks for codes to run up the costs or to
     * keep shoppers out. The nos of such an hour are not counted here: they cost nothing.
     */
    @Transactional(readOnly = true)
    public OptionalInt busy() {
        int sent = jdbc.sql("select count(*) from phone_code where sent_at > now() - interval '1 hour' and not laptop")
                .query(Integer.class)
                .single();
        return sent >= BUSY ? OptionalInt.of(sent) : OptionalInt.empty();
    }

    /**
     * "quiet": while the wait is not over, nothing is sent and the wait is said, instead of a no. "email": where a code
     * for an email address goes.
     */
    private Sent send(Phone phone, String address, Purpose purpose, boolean quiet, @Nullable String email) {
        var box = email == null ? "phone" : "email";
        var to = email == null ? null : sentTo(email);
        lock("phone_code:" + phone.number());
        if (to != null) {
            // always after the phone, so that two requests never wait for each other
            lock("phone_code:to:" + to);
        }
        jdbc.sql("delete from phone_code where sent_at < now() - interval '1 day'").update();
        var recent = recent(phone, purpose);
        var now = recent.now();
        var allowed = allowed(recent);
        if (now.isBefore(allowed)) {
            if (quiet) {
                return new Sent(phone, Duration.between(now, allowed));
            }
            throw new Refused(box, "You can ask for a new code in " + words(Duration.between(now, allowed)) + ".");
        }
        if (to != null) {
            var first = jdbc.sql("""
                    select min(sent_at) from phone_code
                    where sent_to = :to and sent_at > now() - interval '1 day'
                    having count(*) >= :most
                    """)
                    .param("to", to)
                    .param("most", TO_ONE_ADDRESS)
                    .query((rs, n) -> rs.getTimestamp(1).toInstant())
                    .optional();
            if (first.isPresent()) {
                var again = words(Duration.between(now, first.get().plus(Duration.ofDays(1))));
                throw new Refused(box, "This address got " + TO_ONE_ADDRESS + " codes today. You can ask for another"
                        + " in " + again + ", or use another address.");
            }
        }

        var from = networks.of(address);
        // the nos of a busy hour count against a network as its codes do, but cost nothing: they are not codes that went
        var hour = jdbc.sql("""
                select count(*) filter (where asker = :asker) as here, count(*) filter (where wide = :wide) as around,
                       count(*) filter (where code and not laptop) as everywhere
                from (select asker, wide, laptop, true as code from phone_code where sent_at > now() - interval '1 hour'
                      union all
                      select asker, wide, false, false from code_refusal where at > now() - interval '1 hour') asked
                """)
                .param("asker", from.asker())
                .param("wide", from.wide())
                .query((rs, n) -> new Hour(rs.getInt("here"), rs.getInt("around"), rs.getInt("everywhere")))
                .single();
        // The laptop and the tests ask from the laptop itself, as often as they need. A real shop sees the addresses
        // of its shoppers, as the server in front of it says them (see "forward-headers-strategy"), and holds up its
        // own address like any other: it only ever sees it when someone made it up.
        if (!from.laptop() && (hour.here() >= FROM_ONE_PLACE || hour.around() >= FROM_AROUND)) {
            throw new Refused(box, FROM_YOUR_NETWORK);
        }
        if (!from.laptop() && hour.everywhere() >= BUSY) {
            boolean refused = hour.everywhere() >= IN_ALL || hour.here() > 0;
            if (!refused && purpose == Purpose.SIGN_IN && !known(phone)) {
                // The no counts against the network as a code would: a network gets one answer in the hour, so that
                // nobody can find out, number after number, which numbers have an account.
                jdbc.sql("insert into code_refusal (asker, wide) values (:asker, :wide)")
                        .param("asker", from.asker())
                        .param("wide", from.wide())
                        .update();
                refused = true;
            }
            if (refused) {
                throw new Refused(box, NOT_NOW);
            }
        }

        var code = Tokens.code();
        jdbc.sql("""
                insert into phone_code (phone, purpose, hash, asker, wide, sent_to, laptop, sent_at, until)
                values (:phone, :purpose, :hash, :asker, :wide, :to, :laptop, now(),
                        now() + make_interval(mins => :minutes))
                """)
                .param("phone", phone.number())
                .param("purpose", purpose.kept)
                .param("hash", hash(phone, email, code))
                .param("asker", from.asker())
                .param("wide", from.wide())
                .param("to", to)
                .param("laptop", from.laptop())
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

        var after = new Recent(recent.codes() + 1, whenever(recent.first(), now), recent.unused() + 1, now, now);
        return new Sent(phone, Duration.between(now, allowed(after)));
    }

    /**
     * Forgets the codes after a day, as the privacy page says, and the nos of a busy hour after the hour. Asking for a
     * code forgets old codes too; this is for the hours when nobody asks.
     */
    @Transactional
    public void tidy() {
        jdbc.sql("delete from phone_code where sent_at < now() - interval '1 day'").update();
        jdbc.sql("delete from code_refusal where at < now() - interval '1 hour'").update();
    }

    private void use(Phone phone, @Nullable String code, Purpose purpose, @Nullable String email) {
        var typed = digits(code);
        if (typed.length() != 6) {
            throw new Refused("code", "The code has 6 digits.");
        }
        lock("phone_code:" + phone.number());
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

    /** One phone, or one email address, at a time: two requests at once cannot both get past a limit or a try. */
    private void lock(String key) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key)
                .query((rs, n) -> n)
                .single();
    }

    /** The codes of one kind sent to a phone in the last day, used or not. */
    private Recent recent(Phone phone, Purpose purpose) {
        return jdbc.sql("""
                select count(*) as codes, min(sent_at) as first, count(*) filter (where used_at is null) as unused,
                       max(sent_at) filter (where used_at is null) as latest, now() as now
                from phone_code
                where phone = :phone and purpose = :purpose and sent_at > now() - interval '1 day'
                """)
                .param("phone", phone.number())
                .param("purpose", purpose.kept)
                .query((rs, n) -> new Recent(rs.getInt("codes"), instant(rs, "first"), rs.getInt("unused"),
                        instant(rs, "latest"), rs.getTimestamp("now").toInstant()))
                .single();
    }

    /**
     * When another code may be sent: once the phone had eight in a day, a day after the first of them; else at once
     * while none waits unused, and otherwise after the wait of as many unused codes. Signing in starts the waits again.
     */
    private static Instant allowed(Recent recent) {
        var now = recent.now();
        if (recent.codes() >= MOST_A_DAY) {
            return whenever(recent.first(), now).plus(Duration.ofDays(1));
        }
        return recent.unused() == 0 ? now : whenever(recent.latest(), now).plus(WAITS.get(recent.unused() - 1));
    }

    /** Whether the phone number has an account. */
    private boolean known(Phone phone) {
        return jdbc.sql("select exists (select 1 from customer where phone = :phone)")
                .param("phone", phone.number())
                .query(Boolean.class)
                .single();
    }

    /** A code for an email address is kept with the address, so that it confirms no other. */
    private static String hash(Phone phone, @Nullable String email, String code) {
        return Tokens.hash(phone.number() + ":" + (email == null ? "" : email + ":") + code);
    }

    /**
     * Where a code for an email address went, so that the codes of a mailbox can be counted: a hash made with a secret
     * of the server, which cannot be turned back into the address.
     */
    private String sentTo(String email) {
        return Tokens.hash(mailboxes + ":" + mailbox(email));
    }

    /**
     * The mailbox an address reaches, to count its codes: most providers bring what is sent to "name+anything" to the
     * mailbox of "name", and Gmail does not see dots, so {@code a.sha+shop@gmail.com} counts as {@code asha@gmail.com}.
     * The address is in small letters already (see {@link Customers#email}).
     */
    static String mailbox(String email) {
        int at = email.lastIndexOf('@');
        if (at < 1) {
            return email;
        }
        var name = email.substring(0, at);
        var domain = email.substring(at + 1);
        int plus = name.indexOf('+');
        if (plus > 0) {
            name = name.substring(0, plus);
        }
        if (domain.equals("gmail.com") || domain.equals("googlemail.com")) {
            name = name.replace(".", "");
            domain = "gmail.com";
        }
        return name + "@" + domain;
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
