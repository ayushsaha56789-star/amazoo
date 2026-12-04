package app.shop.backoffice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import app.shop.complaints.Complaints;
import app.shop.messages.Outbox;
import app.shop.orders.Orders;
import app.shop.staff.Person;

import io.swagger.v3.oas.annotations.Operation;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Complaints, for who answers shoppers: the open ones with the nearest deadline first, a first answer within 48 hours
 * and a resolution within a month. Every answer and the close are texted to the shopper, and written to the log. The
 * texts and emails that went to a shopper in the last week are there too, with their codes hidden, to answer "I never
 * got it".
 */
@RestController
@RequestMapping("/api/admin/complaints")
class AnswerController {

    /**
     * One complaint of the list. "due" is the next deadline of the shop, "late" says that it passed; "waiting" says
     * that the shopper wrote last, and nobody answered that yet. "first" is the start of what the shopper wrote.
     */
    record ComplaintLine(String number, Complaints.About about, Complaints.Progress state, String phone,
            @Nullable String order, Instant madeAt, @Nullable Instant due, boolean late, boolean waiting, String first,
            @Nullable Instant closedAt) {}

    /** A page of the list, and how many complaints are open, and late, of all. */
    record ComplaintList(List<ComplaintLine> lines, int total, int page, int pages, int open, int late) {}

    /** What was written, by the shopper or by a person of the shop; "by" is who of the shop. */
    record ComplaintNote(boolean fromShop, @Nullable String by, String body, Instant at) {}

    /** The order a complaint is about, as far as it helps to answer: where it is, and its parcel. */
    record ComplaintOrder(String number, Orders.Status status, Instant placedAt, LocalDate arrivesOn, String total,
            @Nullable String courier, @Nullable String tracking, @Nullable String link) {}

    /**
     * A text that went to the phone, or an email to the "email" address of its account; a code in it is hidden.
     * "state" says whether it left, and "trouble" what went wrong the last time it was tried.
     */
    record SentText(String purpose, @Nullable String email, String body, Instant at, Outbox.SendState state,
            @Nullable String trouble) {}

    /** The texts and emails of the last week to the person with a phone, newest first. */
    record SentTexts(String phone, List<SentText> texts) {}

    /** One complaint, with everything that was written, its order, and the texts of the last week to its phone. */
    record ComplaintFile(String number, Complaints.About about, Complaints.Progress state, String phone,
            @Nullable ComplaintOrder order, Instant madeAt, Instant answerBy, Instant resolveBy,
            @Nullable Instant answeredAt, @Nullable Instant closedAt, @Nullable String closedBy, @Nullable Instant due,
            boolean late, boolean waiting, List<ComplaintNote> notes, List<SentText> texts) {}

    /** An answer, or what was done, for the shopper. */
    record AnswerText(@Nullable String words) {}

    private final AnswerDesk desk;

    AnswerController(AnswerDesk desk) {
        this.desk = desk;
    }

    /** Open ones, or with "closed" the closed ones; "q" looks for a complaint, an order or a phone number. */
    @GetMapping
    ComplaintList list(@RequestParam(defaultValue = "false") boolean closed, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "1") int page) {
        return desk.list(closed, q, page);
    }

    /** The texts and emails of the last week to the person with a mobile number, as it may be typed. */
    @GetMapping("/texts")
    @Operation(operationId = "sentTexts")
    SentTexts texts(@RequestParam(defaultValue = "") String phone) {
        return desk.texts(phone);
    }

    /** The complaint with this number: C-123456, or its six digits. */
    @GetMapping("/{number}")
    ComplaintFile complaint(@PathVariable String number) {
        return desk.one(number);
    }

    @PostMapping("/{number}/answer")
    ComplaintFile answer(@PathVariable String number, @RequestBody AnswerText text,
            @AuthenticationPrincipal Person person) {
        return desk.answer(number, person.id(), text.words());
    }

    /** Closes it, saying what was done. Pressed twice, it is closed once. */
    @PostMapping("/{number}/close")
    ComplaintFile close(@PathVariable String number, @RequestBody AnswerText text,
            @AuthenticationPrincipal Person person) {
        return desk.close(number, person.id(), text.words());
    }
}
