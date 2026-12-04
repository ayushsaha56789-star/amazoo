package app.shop.backoffice;

import java.time.Instant;
import java.util.List;

import app.shop.backoffice.AnswerController.ComplaintFile;
import app.shop.backoffice.AnswerController.ComplaintLine;
import app.shop.backoffice.AnswerController.ComplaintList;
import app.shop.backoffice.AnswerController.ComplaintNote;
import app.shop.backoffice.AnswerController.ComplaintOrder;
import app.shop.backoffice.AnswerController.SentText;
import app.shop.backoffice.AnswerController.SentTexts;
import app.shop.complaints.Complaints;
import app.shop.complaints.Complaints.Complaint;
import app.shop.customer.Phone;
import app.shop.messages.Outbox;
import app.shop.orders.Orders;
import app.shop.platform.NotFound;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The answers to complaints. Each answer and each close is written to the log of the complaint; what was written is
 * kept with the complaint itself, not in the log.
 */
@Service
class AnswerDesk {

    static final int PAGE = 50;
    private static final String MISSING = "There is no complaint with this number.";

    private final Complaints complaints;
    private final Orders orders;
    private final Outbox outbox;
    private final ActivityLog log;

    AnswerDesk(Complaints complaints, Orders orders, Outbox outbox, ActivityLog log) {
        this.complaints = complaints;
        this.orders = orders;
        this.outbox = outbox;
        this.log = log;
    }

    ComplaintList list(boolean closed, String words, int page) {
        int at = Math.max(1, page);
        var found = complaints.listed(closed, words.strip().replaceAll("\\s+", " "), (at - 1) * PAGE, PAGE);
        int pages = Math.max(1, (found.total() + PAGE - 1) / PAGE);
        var now = Instant.now();
        var lines = found.complaints().stream().map(c -> new ComplaintLine(c.shown(), c.about(), c.state(),
                shown(c.phone()), c.order() == null ? null : Orders.shown(c.order()), c.madeAt(), c.due(), c.late(now),
                c.waiting(), c.first(), c.closedAt())).toList();
        return new ComplaintList(lines, found.total(), at, pages, found.open(), found.late());
    }

    ComplaintFile one(String number) {
        return file(complaints.withNumber(number(number)).orElseThrow(() -> new NotFound(MISSING)));
    }

    @Transactional
    ComplaintFile answer(String number, long staff, @Nullable String words) {
        var c = complaints.answer(number(number), staff, words);
        log.write("complaint", c.id(), "Answered complaint " + c.shown() + ".");
        return file(c);
    }

    @Transactional
    ComplaintFile close(String number, long staff, @Nullable String words) {
        var moved = complaints.close(number(number), staff, words);
        var c = moved.complaint();
        if (moved.moved()) {
            log.write("complaint", c.id(), "Closed complaint " + c.shown() + ".");
        }
        return file(c);
    }

    SentTexts texts(String typed) {
        var phone = Phone.of(typed);
        return new SentTexts(phone.shown(), sent(phone.number()));
    }

    private ComplaintFile file(Complaint c) {
        var notes = c.messages().stream().map(m -> new ComplaintNote(m.fromShop(), m.by(), m.body(), m.at())).toList();
        var order = c.order() == null ? null : orders.withNumber(c.order()).map(o -> {
            var s = o.shipment();
            return new ComplaintOrder(o.shown(), o.status(), o.placedAt(), o.arrivesOn(), Phrases.rupees(o.total()),
                    s == null ? null : s.courier(), s == null ? null : s.tracking(), s == null ? null : s.link());
        }).orElse(null);
        return new ComplaintFile(c.shown(), c.about(), c.state(), shown(c.phone()), order, c.madeAt(), c.answerBy(),
                c.resolveBy(), c.answeredAt(), c.closedAt(), c.closedBy(), c.due(), c.late(Instant.now()), c.waiting(),
                notes, sent(c.phone()));
    }

    private List<SentText> sent(String phone) {
        return outbox.lastWeekTo(phone).stream()
                .map(t -> new SentText(t.purpose(), t.email(), t.body(), t.at(), t.state(), t.trouble()))
                .toList();
    }

    private static int number(String typed) {
        return Complaints.number(typed).orElseThrow(() -> new NotFound(MISSING));
    }

    private static String shown(String phone) {
        return new Phone(phone).shown();
    }
}
