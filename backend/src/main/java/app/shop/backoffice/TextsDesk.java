package app.shop.backoffice;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import app.shop.messages.Outbox;
import app.shop.messages.Registration;
import app.shop.messages.Sending;
import app.shop.messages.SmsText;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The texts of the shop as the owner registers them on the DLT platform: the sender ID, the ID of the business there,
 * and the template ID of every text; and how sending goes. The keys of the SMS and email services are never here: they
 * are only set on the server. Only the owner sees and changes this, and every change is written to the log.
 */
@Service
class TextsDesk {

    /** A sender ID: 3 to 11 capital letters or digits; most are 6 letters, such as AMAZOO. */
    private static final Pattern HEADER = Pattern.compile("[A-Z0-9]{3,11}");

    /** An ID of the DLT platform: digits, usually 19. */
    private static final Pattern ID = Pattern.compile("[0-9]{12,25}");

    private static final String COPY = " Please copy it again from the DLT platform.";

    /** Where a text is on the DLT platform. */
    enum TextState {
        /** Registered with the words it has now. */
        REGISTERED,
        /** Registered, but its words changed since, as with a new name of the shop: it is not sent until registered again. */
        CHANGED,
        /** Not registered yet: it is not sent. */
        NOT_REGISTERED
    }

    /**
     * One text of the list. "words" are to be registered as they are, with {#var#} where they change; "example" is a
     * text as a phone gets it; "type" is the kind of template to choose on the DLT platform. "templateId" is empty
     * until the owner writes it.
     */
    record RegisteredText(String key, String title, String type, String words, String example, String templateId,
            TextState state, @Nullable Instant registeredAt) {}

    /** What went wrong with a message the last time it was tried; "given" when it is not tried again. */
    record SendingTrouble(String channel, String to, String purpose, String trouble, Instant at, boolean given) {}

    /**
     * How sending goes: whether this server only shows its messages in a test inbox, whether an SMS service and an
     * email service are set up on it, and what is wrong with their settings; the only phone numbers it sends to, if any;
     * what waits now, what was sent and what was given up in the last 24 hours, and the last troubles.
     */
    record SendingState(boolean testInbox, boolean sms, @Nullable String smsProblem, boolean email,
            @Nullable String emailProblem, List<String> onlyTo, int waiting, int sent, int given,
            List<SendingTrouble> troubles) {}

    /** The texts, as the owner registered them, and how sending goes. */
    record TextRegistration(String header, String entity, List<RegisteredText> texts, SendingState sending) {}

    private final Registration registration;
    private final Sending sending;
    private final Outbox outbox;
    private final Settings settings;
    private final ActivityLog log;

    TextsDesk(Registration registration, Sending sending, Outbox outbox, Settings settings, ActivityLog log) {
        this.registration = registration;
        this.sending = sending;
        this.outbox = outbox;
        this.settings = settings;
        this.log = log;
    }

    TextRegistration page() {
        var sender = settings.sender();
        var texts = registration.lines().stream().map(line -> {
            var template = line.template();
            var state = template == null ? TextState.NOT_REGISTERED
                    : line.current() ? TextState.REGISTERED : TextState.CHANGED;
            return new RegisteredText(line.text().name(), line.text().title(), type(line.text()), line.words(),
                    line.example(), template == null ? "" : template.id(), state,
                    template == null ? null : template.at());
        }).toList();
        var setup = sending.setup();
        var report = outbox.report();
        var troubles = report.troubles().stream()
                .map(t -> new SendingTrouble(t.channel(), t.to(), t.purpose(), t.trouble(), t.at(), t.given()))
                .toList();
        return new TextRegistration(sender.header(), sender.entity(), texts, new SendingState(setup.testInbox(),
                setup.sms(), setup.smsProblem(), setup.email(), setup.emailProblem(), setup.onlyTo(), report.waiting(),
                report.sent(), report.given(), troubles));
    }

    /**
     * Keeps what the owner copied from the DLT platform. Each may stay empty until it is there; a text without a
     * template ID is not sent.
     */
    @Transactional
    TextRegistration change(Forms.TextRegistrationText text) {
        var header = text.header().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        if (!header.isEmpty() && !HEADER.matcher(header).matches()) {
            throw new Refused("header", "A sender ID has 3 to 11 capital letters or digits, most often 6 letters, such"
                    + " as AMAZOO." + COPY);
        }
        var entity = digits("entity", text.entity(), "The ID of the business");
        var typed = text.templateIds();
        var ids = new EnumMap<SmsText, String>(SmsText.class);
        var used = new HashMap<String, SmsText>();
        for (var t : SmsText.values()) {
            var id = digits(t.name(), typed.getOrDefault(t.name(), ""), "A template ID");
            var other = used.putIfAbsent(id, t);
            if (!id.isEmpty() && other != null) {
                throw new Refused(t.name(), "This is the template ID of \"" + other.title() + "\" too: each text has its"
                        + " own." + COPY);
            }
            ids.put(t, id);
        }

        var before = page();
        var changes = new ArrayList<Change>();
        differ(changes, "Sender ID", before.header(), header);
        differ(changes, "ID of the business", before.entity(), entity);
        for (var line : before.texts()) {
            differ(changes, "Template ID of \"" + line.title() + "\"", line.templateId(),
                    ids.get(SmsText.valueOf(line.key())));
        }
        if (!changes.isEmpty()) {
            settings.change(Map.of("sms.header", header, "sms.entity", entity));
            registration.change(ids);
            log.write("shop", 0, "Changed the registration of the texts.", changes);
        }
        return page();
    }

    /** The kind of template on the DLT platform: a text a shopper asked for, or one they agreed to get. */
    private static String type(SmsText text) {
        return text == SmsText.BACK_IN_STOCK || text == SmsText.PRICE_DOWN ? "Service Explicit" : "Service Implicit";
    }

    /** An ID of the DLT platform, without its spaces; empty stays empty. */
    private static String digits(String field, String typed, String what) {
        var id = typed.replaceAll("\\s+", "");
        if (!id.isEmpty() && !ID.matcher(id).matches()) {
            throw new Refused(field, what + " on the DLT platform has only digits, most often 19." + COPY);
        }
        return id;
    }

    private static void differ(List<Change> out, String what, String before, String after) {
        if (!before.equals(after)) {
            out.add(new Change(what, Phrases.brief(before), Phrases.brief(after)));
        }
    }
}
