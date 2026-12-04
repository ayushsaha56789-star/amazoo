package app.shop.messages;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes what waits in the outbox to the services that send it: texts to the SMS service, emails to the email service.
 * What a service did not take is tried again: after half a minute, then 2 minutes, 10, an hour and 3 hours; a code
 * sooner, while it still works. After six tries, or when trying again cannot help, the message is given up, and the
 * owner sees why in Texts in the admin. A code the service may have sent all the same, as when it did not answer in
 * time, is not sent again: each copy costs money, and the shopper can ask for a new one. A text only leaves with the
 * words it was registered with, as the DLT platform stops any other. The services and their keys are set on the server
 * only ({@link SmsSetup}, {@link MailSetup}).
 *
 * <p>While the shop is not open yet, the server may be told to send only to a few phone numbers
 * (SHOP_TEXTS_ONLY_TO); the others are given up. Emails to the owners always go. A shop with a test inbox sends
 * nothing at all.
 */
@Component
public class Sending {

    /**
     * How sending is set up on this server, for the owner; nothing in it is secret. A problem says what is wrong with
     * the settings of a service. "onlyTo" are the only phone numbers that get messages, when there are any.
     */
    public record Setup(boolean testInbox, boolean sms, @Nullable String smsProblem, boolean email,
            @Nullable String emailProblem, List<String> onlyTo) {}

    /**
     * A text as the SMS service gets it. "to" is +91 and ten digits; "values" are what changes in its words; "id" is
     * the same at each try of this text, and another for every other text, so that a service can leave out a repeat.
     */
    record OutgoingSms(String to, String text, String template, String sender, String entity, List<String> values,
            String id) {}

    /** An email as the email service gets it, with the name of the shop, and where answers go, if anywhere. */
    record OutgoingMail(String to, String subject, String body, String shop, String replyTo) {}

    interface SmsService {
        void send(OutgoingSms sms) throws Trouble;
    }

    interface MailService {
        void send(OutgoingMail mail) throws Trouble;
    }

    /**
     * Why a message was not sent, in words for the owner. "last": trying again does not help. "maybeSent": the service
     * may have taken it all the same, as when it did not answer in time.
     */
    static final class Trouble extends Exception {

        private final boolean last;
        private final boolean maybeSent;

        Trouble(String words) {
            this(words, false);
        }

        Trouble(String words, boolean last) {
            this(words, last, false);
        }

        private Trouble(String words, boolean last, boolean maybeSent) {
            super(words, null, false, false);
            this.last = last;
            this.maybeSent = maybeSent;
        }

        /** The service may have taken the message all the same, as when it did not answer in time. */
        static Trouble maybeSent(String words) {
            return new Trouble(words, false, true);
        }

        boolean last() {
            return last;
        }

        boolean maybeSent() {
            return maybeSent;
        }
    }

    private record Waiting(long id, String channel, String to, @Nullable String phone, @Nullable String subject,
            String body, @Nullable String textKey, @Nullable String variables, int tries, Instant at) {

        boolean code() {
            return Outbox.CODE.matcher(body).find();
        }
    }

    /** How many messages are taken at a time. */
    static final int BATCH = 10;

    /** How often a message is tried at most. */
    static final int TRIES = 6;

    /** The waits after the first, the second, ... try that failed. */
    static final List<Duration> WAITS = List.of(Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(10),
            Duration.ofHours(1), Duration.ofHours(3));

    /** The same for a code, which works for ten minutes only. */
    static final List<Duration> CODE_WAITS = List.of(Duration.ofSeconds(15), Duration.ofSeconds(30),
            Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(4));

    /** As long as a code works, see {@code Codes}: one that could not be sent by then is given up. */
    static final Duration CODE_WORKS = Duration.ofMinutes(10);

    private static final int LONGEST_TROUBLE = 300;
    private static final String NOT_ON_LIST = "This server only sends to the phone numbers on its list for now"
            + " (SHOP_TEXTS_ONLY_TO).";
    private static final Logger log = LoggerFactory.getLogger(Sending.class);

    private final JdbcClient jdbc;
    private final Settings settings;
    private final Registration registration;
    private final boolean testInbox;
    private final Set<String> onlyTo;
    private final @Nullable SmsService sms;
    private final @Nullable String smsProblem;
    private final @Nullable MailService mail;
    private final @Nullable String mailProblem;

    @Autowired
    Sending(JdbcClient jdbc, Settings settings, Registration registration, SmsSetup smsSetup, MailSetup mailSetup,
            @Value("${shop.texts.test-inbox:false}") boolean testInbox,
            @Value("${shop.texts.only-to:}") String onlyTo) {
        if (testInbox && (smsSetup.set() || mailSetup.set())) {
            throw new IllegalStateException("The test inbox (SHOP_TEST_INBOX) is on while texts or emails are set up"
                    + " to leave (SHOP_SMS_URL, SHOP_MAIL_HOST). It shows every sign-in code to whoever opens the"
                    + " website: switch it off on a shop that sends.");
        }
        this.jdbc = jdbc;
        this.settings = settings;
        this.registration = registration;
        this.testInbox = testInbox;
        this.onlyTo = numbers(onlyTo);
        SmsService sms = null;
        String smsProblem = null;
        if (smsSetup.set()) {
            try {
                sms = new HttpSms(smsSetup);
            } catch (IllegalArgumentException e) {
                smsProblem = e.getMessage();
                log.warn("Texts cannot be sent: {}", smsProblem);
            }
        }
        MailService mail = null;
        String mailProblem = null;
        if (mailSetup.set()) {
            try {
                mail = new SmtpMail(mailSetup);
            } catch (IllegalArgumentException e) {
                mailProblem = e.getMessage();
                log.warn("Emails cannot be sent: {}", mailProblem);
            }
        }
        this.sms = sms;
        this.smsProblem = smsProblem;
        this.mail = mail;
        this.mailProblem = mailProblem;
    }

    /** For the tests: a shop that sends through these services. */
    Sending(JdbcClient jdbc, Settings settings, Registration registration, @Nullable SmsService sms,
            @Nullable MailService mail, String onlyTo) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.registration = registration;
        this.testInbox = false;
        this.onlyTo = numbers(onlyTo);
        this.sms = sms;
        this.smsProblem = null;
        this.mail = mail;
        this.mailProblem = null;
    }

    /** How sending is set up on this server. */
    public Setup setup() {
        return new Setup(testInbox, sms != null, smsProblem, mail != null, mailProblem, List.copyOf(onlyTo));
    }

    @Scheduled(initialDelay = 10_000, fixedDelay = 2_000)
    void tick() {
        if (testInbox) {
            return;
        }
        try {
            while (sendWaiting() == BATCH) {
                // more waits
            }
        } catch (RuntimeException e) {
            log.warn("Sending stopped for a moment: {}", e.getClass().getName());
        }
    }

    /**
     * Sends the messages whose time has come, at most a batch, and says how many it tried. Each is marked first, so
     * that it is not taken twice; one that is never answered for, as when the server stops, is taken again after
     * three minutes.
     */
    int sendWaiting() {
        var taken = jdbc.sql("""
                update outbox_message
                set tries = tries + 1, tried_at = now(), next_try = now() + interval '3 minutes'
                where id in (select id from outbox_message
                             where sent_at is null and failed_at is null and next_try <= now()
                             order by next_try, id
                             limit :batch
                             for update skip locked)
                returning id, channel, recipient, phone, subject, body, text_key, variables, tries, created_at
                """)
                .param("batch", BATCH)
                .query((rs, n) -> new Waiting(rs.getLong("id"), rs.getString("channel"), rs.getString("recipient"),
                        rs.getString("phone"), rs.getString("subject"), rs.getString("body"),
                        rs.getString("text_key"), rs.getString("variables"), rs.getInt("tries"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
        taken.stream().sorted(Comparator.comparingLong(Waiting::id)).forEach(this::send);
        return taken.size();
    }

    private void send(Waiting m) {
        try {
            try {
                // an email to the owners is no message of a shopper's phone
                if (!onlyTo.isEmpty() && m.phone() != null && !onlyTo.contains(m.phone())) {
                    throw new Trouble(NOT_ON_LIST, true);
                }
                if (m.code() && m.at().plus(CODE_WORKS).isBefore(Instant.now())) {
                    throw new Trouble("The code stopped working before it could be sent.", true);
                }
                if (m.channel().equals("sms")) {
                    sendText(m);
                } else {
                    sendMail(m);
                }
            } catch (RuntimeException e) {
                log.warn("Message {} ({}) could not be sent: {}", m.id(), m.channel(), e.getClass().getName());
                throw new Trouble("Something went wrong on the server while it was sent.");
            }
            jdbc.sql("update outbox_message set sent_at = now(), trouble = null where id = :id")
                    .param("id", m.id())
                    .update();
        } catch (Trouble t) {
            failed(m, t);
        }
    }

    private void sendText(Waiting m) throws Trouble {
        if (sms == null) {
            throw new Trouble(smsProblem != null ? smsProblem : "No SMS service is set up on this server yet.");
        }
        var text = SmsText.named(Objects.requireNonNullElse(m.textKey(), ""))
                .orElseThrow(() -> new Trouble("This text is not one of the list of texts.", true));
        var sender = settings.sender();
        if (sender.header().isBlank()) {
            throw new Trouble("The sender ID of the texts is not written yet: see Texts in the admin.");
        }
        var template = registration.template(text).orElseThrow(() -> new Trouble("This text is not registered yet:"
                + " write its template ID in Texts in the admin."));
        if (!SmsText.fits(template.words(), m.body())) {
            throw new Trouble("Its words are not those it was registered with, as after a new name of the shop:"
                    + " register it again, and write its new template ID in Texts in the admin.");
        }
        var values = m.variables() == null || m.variables().isEmpty() ? List.<String>of()
                : List.of(m.variables().split("\n", -1));
        // the second it was written, and its number: the same at each try, and not the same for a text of another
        // server, such as a test server with the same service
        var id = Long.toString(m.at().getEpochSecond()) + m.id();
        sms.send(new OutgoingSms(m.to(), m.body(), template.id(), sender.header(), sender.entity(), values, id));
    }

    private void sendMail(Waiting m) throws Trouble {
        if (mail == null) {
            throw new Trouble(mailProblem != null ? mailProblem : "No email service is set up on this server yet.");
        }
        var shop = settings.shopName();
        mail.send(new OutgoingMail(m.to(), Objects.requireNonNullElse(m.subject(), shop), m.body(), shop,
                settings.care().email().strip()));
    }

    /** Keeps why, and tries again later, or gives it up. */
    private void failed(Waiting m, Trouble t) {
        var words = Objects.requireNonNullElse(t.getMessage(), "It was not sent.");
        var trouble = words.length() <= LONGEST_TROUBLE ? words : words.substring(0, LONGEST_TROUBLE - 1) + "…";
        // a code the service may have sent is not sent again: each copy costs money, and the shopper asks for a new one
        if (t.last() || m.tries() >= TRIES || t.maybeSent() && m.code()) {
            jdbc.sql("update outbox_message set failed_at = now(), trouble = :trouble where id = :id")
                    .param("trouble", trouble).param("id", m.id())
                    .update();
            log.warn("Message {} ({}) is given up: {}", m.id(), m.channel(), trouble);
            return;
        }
        var waits = m.code() ? CODE_WAITS : WAITS;
        var wait = waits.get(Math.min(m.tries(), waits.size()) - 1);
        jdbc.sql("""
                update outbox_message set next_try = now() + make_interval(secs => :seconds), trouble = :trouble
                where id = :id
                """)
                .param("seconds", wait.toSeconds()).param("trouble", trouble).param("id", m.id())
                .update();
        log.warn("Message {} ({}) is tried again in {}: {}", m.id(), m.channel(), wait, trouble);
    }

    /** The phone numbers of a list such as "+91 98000 00001, 9800000002", as +91 and ten digits. */
    static Set<String> numbers(String list) {
        var numbers = new LinkedHashSet<String>();
        Arrays.stream(list.split("[,;]")).map(number -> number.replaceAll("[^0-9]", "")).forEach(digits -> {
            if (digits.length() >= 10) {
                numbers.add("+91" + digits.substring(digits.length() - 10));
            } else if (!digits.isEmpty()) {
                log.warn("SHOP_TEXTS_ONLY_TO has a number that is too short; it is left out.");
            }
        });
        return numbers;
    }
}
