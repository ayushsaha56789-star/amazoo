package app.shop.backoffice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.shop.orders.Orders;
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
 * The orders, for who packs them: what to pack, hand to the courier and see delivered, one step at a time; and the
 * parcels that were not delivered, which come back and are checked. A step pressed twice is taken once; a step back or
 * one skipped is refused.
 */
@RestController
@RequestMapping("/api/admin/orders")
class DispatchController {

    /** How many orders are at a step now. */
    record StepCount(Orders.Status step, int count) {}

    /**
     * One line of the list: who, where, how much, and how far it is. "refusals" counts the parcels of other orders to
     * the same mobile number that were refused at the door; "call" says that the shopper is called before it is packed.
     * "paidOnline" says that the order was paid online: the courier collects nothing at the door.
     */
    record DispatchRow(String number, Orders.Status status, Instant confirmedAt, String name, String city, String pin,
            String phone, int things, String total, LocalDate arrivesOn, int refusals, boolean call,
            boolean paidOnline) {}

    record DispatchList(List<DispatchRow> rows, int total, int page, int pages, List<StepCount> counts) {}

    record ShipTo(String name, String house, String area, String city, String state, String pin) {}

    record DispatchLine(String sku, String name, String colour, String size, int quantity, String each, String sum) {}

    record DispatchStep(Orders.Status step, Instant at) {}

    /** The parcel as it was handed to the courier. */
    record Handed(String courier, String tracking, @Nullable String link, Instant at) {}

    /**
     * A parcel that was not delivered: why, the shop's words about it, and when it was said. Once it is back and
     * checked, "fine" says how many of each line of the order went back on the shelf, and "damage" what was not fine.
     */
    record ParcelBack(Orders.Undelivered reason, String words, Instant at, @Nullable Instant checkedAt,
            List<Integer> fine, String damage) {}

    /** The parcels of other orders to the same mobile number that came back, and how many of those were refused. */
    record OtherParcels(int back, int refused) {}

    /**
     * The call before packing, for an order whose mobile number had 2 parcels or more refused at the door: "saidYes"
     * is when the shopper said yes on the phone, and null until they did. Until then it is not packed.
     */
    record CallFirst(@Nullable Instant saidYes) {}

    /**
     * One order, with all that is needed to pack it and to send it. "invoice" is the number of its invoice, made when
     * it was packed; with it come its invoice and the label of its parcel, to print. "cameBack" is there once its
     * parcel was not delivered, "others" when parcels of other orders to its mobile number came back, and "call" when
     * so many of those were refused that the shopper is called before it is packed. "paidOnline" says that it was paid
     * online: the courier collects nothing at the door, and when it is cancelled or not delivered, the money goes back.
     * "coupon" is the code it was placed with, if any, and "discount" what that took off: the lines are before it, and
     * the total after it.
     */
    record DispatchOrder(String number, Orders.Status status, String phone, ShipTo address, List<DispatchLine> lines,
            String items, String delivery, String total, LocalDate arrivesOn, List<DispatchStep> steps,
            @Nullable Handed parcel, @Nullable String cancelledBy, @Nullable String cancelReason,
            @Nullable String invoice, @Nullable ParcelBack cameBack, @Nullable OtherParcels others,
            @Nullable CallFirst call, boolean paidOnline, @Nullable String coupon, @Nullable String discount) {}

    /** The courier and the number of the parcel; "link" follows it on the courier's website. */
    record HandOver(
            @NotBlank(message = "Please write the courier.") @Size(max = 60, message = "Please keep this under 60 letters.") String courier,
            @NotBlank(message = "Please write the number of the parcel.") @Size(max = 40, message = "This number is too long.") String tracking,
            @Nullable @Size(max = 300, message = "This link is too long.") String link) {}

    /** What the shopper said when the shop called before packing: yes, pack it; or no, cancel it. */
    record CallAnswer(@NotNull(message = "Please say what the shopper said.") Boolean yes) {}

    /** Why the shop cancels: the shopper reads it in a text. */
    record CancelText(
            @NotNull @NotBlank(message = "Please write why, for the shopper.") @Size(max = 300, message = "Please keep this under 300 letters.") String reason) {}

    /** Why the parcel was not delivered, as the courier says. "words" are for the shop only, and needed for OTHER. */
    record NotDeliveredText(
            @NotNull(message = "Please choose why it was not delivered.") Orders.Undelivered reason,
            @Nullable @Size(max = 300, message = "Please keep this under 300 letters.") String words) {}

    /**
     * The parcel that came back, checked: how many of each line of the order are fine, in the order of its lines; and
     * what was missing or not fine, needed when anything was.
     */
    record BackText(
            @NotNull(message = "Please say for each thing of the order how many are fine.") List<@NotNull Integer> fine,
            @Nullable @Size(max = 300, message = "Please keep this under 300 letters.") String damage) {}

    private final DispatchDesk desk;

    DispatchController(DispatchDesk desk) {
        this.desk = desk;
    }

    /** "step" keeps the orders at one step; "q" looks in numbers, phones, names, towns and PIN codes. */
    @GetMapping
    DispatchList list(@RequestParam(required = false) @Nullable String step, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "1") int page) {
        return desk.list(step, q, page);
    }

    @GetMapping("/{number}")
    DispatchOrder order(@PathVariable String number) {
        return desk.order(number);
    }

    /** The invoice of a packed order, as a PDF: printed, it goes in the box. Who keeps the money may read it too. */
    @GetMapping(path = "/{number}/invoice", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> invoice(@PathVariable String number) {
        var paper = desk.invoice(number);
        return Papers.download(paper.name(), paper.pdf());
    }

    /** The label of the parcel of a packed order, 4 by 6 inches, as a PDF for the label printer. */
    @GetMapping(path = "/{number}/label", produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> label(@PathVariable String number) {
        var paper = desk.label(number);
        return Papers.download(paper.name(), paper.pdf());
    }

    @PostMapping(path = "/{number}/packed", consumes = MediaType.APPLICATION_JSON_VALUE)
    DispatchOrder packed(@PathVariable String number) {
        return desk.packed(number);
    }

    @PostMapping("/{number}/shipped")
    DispatchOrder shipped(@PathVariable String number, @Valid @RequestBody HandOver parcel) {
        return desk.shipped(number, parcel);
    }

    @PostMapping(path = "/{number}/out", consumes = MediaType.APPLICATION_JSON_VALUE)
    DispatchOrder out(@PathVariable String number) {
        return desk.out(number);
    }

    @PostMapping(path = "/{number}/delivered", consumes = MediaType.APPLICATION_JSON_VALUE)
    DispatchOrder delivered(@PathVariable String number) {
        return desk.delivered(number);
    }

    @PostMapping("/{number}/cancel")
    DispatchOrder cancel(@PathVariable String number, @Valid @RequestBody CancelText text) {
        return desk.cancel(number, text.reason());
    }

    /**
     * The shop called the shopper before packing, as it does once parcels to their mobile number were refused at the
     * door twice: on a yes the order may be packed, on a no it is cancelled, and the shopper gets a text.
     */
    @PostMapping("/{number}/call")
    DispatchOrder call(@PathVariable String number, @Valid @RequestBody CallAnswer answer,
            @AuthenticationPrincipal Person person) {
        return desk.called(number, answer.yes(), person.id());
    }

    /** The courier could not deliver the parcel, such as refused at the door: it comes back, and nothing is to be paid. */
    @PostMapping("/{number}/not-delivered")
    DispatchOrder notDelivered(@PathVariable String number, @Valid @RequestBody NotDeliveredText text,
            @AuthenticationPrincipal Person person) {
        return desk.notDelivered(number, text, person.id());
    }

    /** The parcel that was not delivered is back and checked: what is fine goes back on the shelf. */
    @PostMapping("/{number}/back")
    DispatchOrder back(@PathVariable String number, @Valid @RequestBody BackText text,
            @AuthenticationPrincipal Person person) {
        return desk.back(number, text, person.id());
    }
}
