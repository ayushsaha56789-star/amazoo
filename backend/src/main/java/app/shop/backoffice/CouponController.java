package app.shop.backoffice;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * For the people of the shop who may change prices: coupons. A coupon takes a percent off the things of an order, up
 * to an amount if they like, or an amount off; it may ask for things of at least an amount, start on a later day, end
 * on a day, go to a number of orders in all, and go to one order of each mobile number. It takes at most half of the
 * things off, and never the delivery; its amounts are whole rupees, and so is what it takes off. A coupon is never changed or deleted, only stopped: one code is one discount, for
 * ever. Every answer is the whole list.
 */
@RestController
@RequestMapping("/api/admin/coupons")
class CouponController {

    /**
     * A coupon as the list shows it: its code, its rules in words, where it stands ("On", "Starts on 1 January", "Used
     * up", "Ended on 31 December" or "Stopped on 2 January"), and how many orders hold it: "used" of "uses", when it
     * goes to a number of orders. "stoppable" says that it has not ended, so it can be stopped.
     */
    record CouponRow(long id, String code, String rules, String state, boolean on, int used, @Nullable Integer uses,
            boolean stoppable, Instant madeAt) {}

    /** The coupons, the newest first, and today in India: the first day a new one may start. */
    record CouponList(List<CouponRow> coupons, LocalDate today) {}

    /**
     * A new coupon: its code, a "percent" off with at most "most" if it is said, or an amount off ("flat"); "minItems"
     * the things cost at least, if anything; the first and the last day it works, in India, from today and with no last
     * day when it works until it is stopped; "uses", the orders it goes to in all, if there is a limit; and "once", one
     * order of each mobile number.
     */
    record CouponForm(
            @Nullable String code,
            @DecimalMin(value = "1", message = CouponDesk.PERCENT) @DecimalMax(value = "50", message = CouponDesk.PERCENT)
            @Digits(integer = 2, fraction = 0, message = CouponDesk.PERCENT) @Nullable BigDecimal percent,
            @Positive(message = CouponDesk.MORE_THAN_0) @DecimalMax(value = "1000000", message = CouponDesk.AT_MOST)
            @Digits(integer = 7, fraction = 2, message = CouponDesk.WHOLE) @Nullable BigDecimal flat,
            @Positive(message = CouponDesk.MORE_THAN_0) @DecimalMax(value = "1000000", message = CouponDesk.AT_MOST)
            @Digits(integer = 7, fraction = 2, message = CouponDesk.WHOLE) @Nullable BigDecimal most,
            @PositiveOrZero(message = CouponDesk.NOT_BELOW_0) @DecimalMax(value = "1000000", message = CouponDesk.AT_MOST)
            @Digits(integer = 7, fraction = 2, message = CouponDesk.WHOLE) @Nullable BigDecimal minItems,
            @Nullable LocalDate startsOn,
            @Nullable LocalDate endsOn,
            @DecimalMin(value = "1", message = CouponDesk.USES) @DecimalMax(value = "1000000", message = CouponDesk.USES)
            @Digits(integer = 7, fraction = 0, message = CouponDesk.USES) @Nullable BigDecimal uses,
            boolean once) {}

    private final CouponDesk desk;

    CouponController(CouponDesk desk) {
        this.desk = desk;
    }

    @GetMapping
    CouponList list() {
        return desk.list();
    }

    @PostMapping
    CouponList make(@Valid @RequestBody CouponForm form) {
        return desk.make(form);
    }

    /** It takes nothing off from now on, also in the carts that have it; the orders that had it keep what it took. */
    @PostMapping("/{id}/stop")
    CouponList stop(@PathVariable long id) {
        return desk.stop(id);
    }
}
