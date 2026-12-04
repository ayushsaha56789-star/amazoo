package app.shop.staff;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import app.shop.messages.Outbox;
import app.shop.settings.Settings;

import org.springframework.stereotype.Component;

/**
 * Tells a person of the shop, and the owners, that somebody typed the right password of the person's account and then
 * so many codes that were not right that a wait began: whoever it was may know the password.
 */
@Component
class WrongCodes {

    /** What the emails are for, in the outbox. */
    static final String PURPOSE = "wrong-codes";

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter WHEN = new DateTimeFormatterBuilder()
            .appendPattern("h:mm ")
            .appendText(ChronoField.AMPM_OF_DAY, Map.of(0L, "am", 1L, "pm"))
            .appendPattern(" 'on' EEEE d MMMM")
            .toFormatter(Locale.ENGLISH);

    private final Outbox outbox;
    private final Owners owners;
    private final Settings settings;
    private final Clock clock;

    WrongCodes(Outbox outbox, Owners owners, Settings settings, Clock clock) {
        this.outbox = outbox;
        this.owners = owners;
        this.settings = settings;
        this.clock = clock;
    }

    /** After "wrong" codes, the last of them just now; "until" is when the codes of the account may be typed again. */
    void tell(Account a, int wrong, OffsetDateTime until) {
        var shop = settings.shopName();
        var name = a.name();
        var subject = shop + ": " + wrong + " wrong codes for the account of " + name;
        var body = """
                Hello,

                Somebody typed the right password of %s (%s) on the admin website of %s, and then %d codes that \
                were not right, the last one at %s. Codes for this account can be typed again from %s. Each time \
                this happens again, the wait is longer, up to a day.

                If it was %s, there is nothing to do.

                If it was not, somebody else knows the password. %s can choose a new one under "Your account" in \
                the admin, while still signed in there. An owner of the shop can also make a link for a new \
                password on the Staff page ("New link"), or switch the account off there. A new password ends \
                the wait.

                This email goes to %s and to the owners of the shop.
                """.formatted(name, a.email(), shop, wrong, when(OffsetDateTime.now(clock)), when(until), name, name,
                name);
        Stream.concat(Stream.of(a.email()), owners.emails().stream()).distinct()
                .forEach(email -> outbox.toStaff(email, PURPOSE, subject, body));
    }

    /** Such as "3:20 pm on Friday 4 December", in India. */
    private static String when(OffsetDateTime at) {
        return WHEN.format(at.atZoneSameInstant(INDIA));
    }
}
