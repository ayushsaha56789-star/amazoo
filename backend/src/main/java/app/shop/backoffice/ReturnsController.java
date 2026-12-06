package app.shop.backoffice;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.shop.backoffice.DispatchController.DispatchLine;
import app.shop.backoffice.DispatchController.HandOver;
import app.shop.backoffice.DispatchController.Handed;
import app.shop.backoffice.DispatchController.ShipTo;
import app.shop.orders.Returns;
import app.shop.papers.Papers;
import app.shop.staff.Person;

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Returns, for who takes them back and who sends their money: have the parcel collected, check it, take it back or
 * refuse it, and send the money. A step pressed twice is taken once; a step back or one skipped is refused. Where the
 * money goes is shown masked; all of it only to who sends the money, and that is written to the log. The money of an
 * order paid online goes back by itself, to how it was paid, once the return is taken back. Once the money is sent,
 * the return has a credit note, which lowers the invoice of its order.
 */
@RestController
@RequestMapping("/api/admin/returns")
class ReturnsController {

    /** How many returns are at a step now. */
    record ReturnCount(Returns.State step, int count) {}

    /** One line of the list: whose, from where, how much, and how far it is. */
    record ReturnRow(String number, Returns.State step, Instant askedAt, String name, String city, String phone,
            int things, String money) {}

    record ReturnList(List<ReturnRow> rows, int total, int page, int pages, List<ReturnCount> counts) {}

    /**
     * One return, with all that is needed to have it collected, to check it and to send its money. "things" are what
     * comes back; "amount" what they cost, "delivery" the delivery charge that goes back too, and "back" both.
     * "deliveryCharged" is what the order paid for delivery, when it paid any. "sentTo" says where the money goes,
     * masked. The money of an order paid online goes back by itself ("refundTo" SOURCE): its "reference" is the shop's
     * own number of the refund, which the gateway keeps too, and nobody sent it. "creditNote" is the number of its
     * credit note, made when the money was sent.
     */
    record ReturnCase(String number, Returns.State step, String phone, ShipTo address, List<DispatchLine> things,
            Returns.@Nullable Reason reason, String words, String amount, String delivery, String back,
            @Nullable String deliveryCharged, Returns.RefundTo refundTo, String sentTo, @Nullable Handed pickup,
            @Nullable String refusedBecause, @Nullable String reference, @Nullable String refundedBy,
            @Nullable Instant refundedAt, Instant askedAt, @Nullable Instant receivedAt, @Nullable Instant closedAt,
            @Nullable String creditNote) {}

    /** "deliveryBack" gives the delivery charge back too, when the mistake was the shop's. */
    record ReceivedForm(boolean deliveryBack) {}

    /** Why the shop does not take it back: the shopper reads it in a text. */
    record RefuseText(
            @NotNull @NotBlank(message = "Please write why, for the shopper.") @Size(max = 300, message = "Please keep this under 300 letters.") String reason) {}

    /** The bank's reference for the money that was sent (UTR). */
    record MoneySent(
            @NotNull @NotBlank(message = "Please write the bank's reference (UTR).") @Size(max = 60, message = "This reference is too long.") String reference) {}

    /** Where the money of a return goes, all of it; "sentTo" is the same, masked. */
    record PayeeDetails(Returns.RefundTo to, @Nullable String upi, @Nullable String account, @Nullable String ifsc,
            @Nullable String holder, String sentTo, String back) {}

    private final ReturnsDesk desk;

    ReturnsController(ReturnsDesk desk) {
        this.desk = desk;
    }

    /** "step" keeps the returns at one step; "q" looks in order numbers, phones, names and towns. */
    @GetMapping
    ReturnList list(@RequestParam(required = false) @Nullable String step, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "1") int page) {
        return desk.list(step, q, page);
    }

    /** The return of the order with this number. */
    @GetMapping("/{number}")
    ReturnCase one(@PathVariable String number) {
        return desk.one(number);
    }

    /** The credit note of a return whose money was sent, as a PDF. */
    @GetMapping(path = "/{number}/credit-note", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> creditNote(@PathVariable String number) {
        var paper = desk.creditNote(number);
        return Papers.download(paper.name(), paper.pdf());
    }

    @PostMapping("/{number}/pickup")
    ReturnCase pickup(@PathVariable String number, @Valid @RequestBody HandOver parcel) {
        return desk.pickup(number, parcel);
    }

    @PostMapping("/{number}/received")
    ReturnCase received(@PathVariable String number, @RequestBody ReceivedForm form) {
        return desk.received(number, form.deliveryBack());
    }

    @PostMapping("/{number}/refuse")
    ReturnCase refuse(@PathVariable String number, @Valid @RequestBody RefuseText text) {
        return desk.refuse(number, text.reason());
    }

    /** All of where the money goes. Asked for on purpose, as JSON ({}), and written to the log. */
    @PostMapping(path = "/{number}/details", consumes = MediaType.APPLICATION_JSON_VALUE)
    PayeeDetails details(@PathVariable String number) {
        return desk.details(number);
    }

    @PostMapping("/{number}/refunded")
    ReturnCase refunded(@PathVariable String number, @Valid @RequestBody MoneySent sent,
            @AuthenticationPrincipal Person person) {
        return desk.refunded(number, sent.reference(), person.id());
    }
}
