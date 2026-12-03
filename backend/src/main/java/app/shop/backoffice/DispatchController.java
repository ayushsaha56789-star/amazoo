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

import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The orders, for who packs them: what to pack, hand to the courier and see delivered, one step at a time. A step
 * pressed twice is taken once; a step back or one skipped is refused.
 */
@RestController
@RequestMapping("/api/admin/orders")
class DispatchController {

    /** How many orders are at a step now. */
    record StepCount(Orders.Status step, int count) {}

    /** One line of the list: who, where, how much, and how far it is. */
    record DispatchRow(String number, Orders.Status status, Instant confirmedAt, String name, String city, String pin,
            String phone, int things, String total, LocalDate arrivesOn) {}

    record DispatchList(List<DispatchRow> rows, int total, int page, int pages, List<StepCount> counts) {}

    record ShipTo(String name, String house, String area, String city, String state, String pin) {}

    record DispatchLine(String sku, String name, String colour, String size, int quantity, String each, String sum) {}

    record DispatchStep(Orders.Status step, Instant at) {}

    /** The parcel as it was handed to the courier. */
    record Handed(String courier, String tracking, @Nullable String link, Instant at) {}

    /**
     * One order, with all that is needed to pack it and to send it. "invoice" is the number of its invoice, made when
     * it was packed; with it come its invoice and the label of its parcel, to print.
     */
    record DispatchOrder(String number, Orders.Status status, String phone, ShipTo address, List<DispatchLine> lines,
            String items, String delivery, String total, LocalDate arrivesOn, List<DispatchStep> steps,
            @Nullable Handed parcel, @Nullable String cancelledBy, @Nullable String cancelReason,
            @Nullable String invoice) {}

    /** The courier and the number of the parcel; "link" follows it on the courier's website. */
    record HandOver(
            @NotBlank(message = "Please write the courier.") @Size(max = 60, message = "Please keep this under 60 letters.") String courier,
            @NotBlank(message = "Please write the number of the parcel.") @Size(max = 40, message = "This number is too long.") String tracking,
            @Nullable @Size(max = 300, message = "This link is too long.") String link) {}

    /** Why the shop cancels: the shopper reads it in a text. */
    record CancelText(
            @NotNull @NotBlank(message = "Please write why, for the shopper.") @Size(max = 300, message = "Please keep this under 300 letters.") String reason) {}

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
}
