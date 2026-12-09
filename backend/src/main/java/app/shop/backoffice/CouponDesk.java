package app.shop.backoffice;

import java.math.BigDecimal;
import java.time.LocalDate;

import app.shop.backoffice.CouponController.CouponForm;
import app.shop.backoffice.CouponController.CouponList;
import app.shop.backoffice.CouponController.CouponRow;
import app.shop.coupon.Coupons;
import app.shop.coupon.Coupons.Coupon;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.platform.Rupees;
import app.shop.staff.ActivityLog;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coupons, as the people of the shop who may change prices make and stop them on the admin website. Every answer is
 * the whole list, as the page shows it, and every change is in the log.
 */
@Service
class CouponDesk {

    static final String CODE = "A code has 4 to 20 capital letters and digits, such as DIWALI10.";
    static final String PERCENT = "A percent off is a whole number from 1 to 50.";
    static final String MORE_THAN_0 = "The amount must be more than 0.";
    static final String NOT_BELOW_0 = "The amount can be 0 or more.";
    static final String AT_MOST = "The amount can be at most ₹10,00,000.";
    static final String WHOLE = "Whole rupees, without paise, such as 100.";
    static final String USES = "The number of orders is a whole number from 1 to 10,00,000.";

    private static final String SUBJECT = "coupon";
    private static final String GONE = "There is no such coupon.";
    /** A day further ahead than this is a typing mistake in its year. */
    private static final int YEARS_AHEAD = 10;

    private final Coupons coupons;
    private final ActivityLog log;

    CouponDesk(Coupons coupons, ActivityLog log) {
        this.coupons = coupons;
        this.log = log;
    }

    CouponList list() {
        var used = coupons.used();
        return new CouponList(coupons.all().stream().map(c -> row(c, used.getOrDefault(c.id(), 0))).toList(),
                coupons.today());
    }

    /** Makes a coupon from the form, once it is a whole one: the checks of the form itself came first. */
    @Transactional
    CouponList make(CouponForm form) {
        var code = code(form.code());
        whole("flat", form.flat());
        whole("most", form.most());
        whole("minItems", form.minItems());
        var percent = form.percent();
        var flat = form.flat();
        if (percent == null && flat == null) {
            throw new Refused("percent", "Give a percent off, or an amount off.");
        }
        if (percent != null && flat != null) {
            throw new Refused("flat", "A coupon takes a percent off or an amount off, not both.");
        }
        var most = form.most();
        if (most != null && percent == null) {
            throw new Refused("most", "“Up to” goes with a percent off.");
        }
        var minItems = form.minItems() == null ? BigDecimal.ZERO : form.minItems();
        if (flat != null && minItems.compareTo(flat.multiply(BigDecimal.TWO)) < 0) {
            throw new Refused("minItems", "With " + Rupees.of(flat) + " off, the things cost at least "
                    + Rupees.of(flat.multiply(BigDecimal.TWO)) + ": a coupon takes at most half of them off.");
        }
        var today = coupons.today();
        var first = form.startsOn() == null ? today : form.startsOn();
        if (first.isBefore(today)) {
            throw new Refused("startsOn", "A coupon starts today or later.");
        }
        checkYear("startsOn", first, today);
        var last = form.endsOn();
        if (last != null) {
            if (last.isBefore(first)) {
                throw new Refused("endsOn", "A coupon ends on its first day or later.");
            }
            checkYear("endsOn", last, today);
        }
        var uses = form.uses();
        var made = coupons.make(new Coupons.NewCoupon(code, percent == null ? null : percent.intValueExact(), flat, most,
                        minItems, coupons.startOf(first), last == null ? null : Coupons.endOf(last),
                        uses == null ? null : uses.intValueExact(), form.once()))
                .orElseThrow(() -> new Refused("code", "There was a coupon " + code
                        + " already. Please choose another code: one code is one discount, for ever."));
        log.write(SUBJECT, made.id(), "Made the coupon “" + made.code() + "”: " + coupons.rules(made) + ".");
        return list();
    }

    /** A coupon's amounts are whole rupees, so that what it takes off is too; "100.00" is 100. */
    private static void whole(String field, @Nullable BigDecimal amount) {
        if (amount != null && amount.stripTrailingZeros().scale() > 0) {
            throw new Refused(field, WHOLE);
        }
    }

    /**
     * Stops a coupon that has not ended, and says so in the log; one that was stopped or ended already stays as it is,
     * so pressing twice changes nothing.
     */
    @Transactional
    CouponList stop(long id) {
        var coupon = coupons.byId(id).orElseThrow(() -> new NotFound(GONE));
        // used up or not, a coupon that has not ended can be stopped
        if (coupons.state(coupon, 0).stoppable() && coupons.stop(id)) {
            log.write(SUBJECT, id, "Stopped the coupon “" + coupon.code() + "”.");
        }
        return list();
    }

    private CouponRow row(Coupon coupon, int used) {
        var state = coupons.state(coupon, used);
        return new CouponRow(coupon.id(), coupon.code(), coupons.rules(coupon), state.words(), state.on(), used,
                coupon.uses(), state.stoppable(), coupon.madeAt());
    }

    /** The code as it is kept: spaces left out, in capitals. */
    private static String code(@Nullable String typed) {
        var code = typed == null ? "" : Coupons.normal(typed);
        if (!Coupons.wellFormed(code)) {
            throw new Refused("code", CODE);
        }
        return code;
    }

    private static void checkYear(String field, LocalDate day, LocalDate today) {
        if (day.isAfter(today.plusYears(YEARS_AHEAD))) {
            throw new Refused(field, "That is more than " + YEARS_AHEAD + " years from now. Please check the year.");
        }
    }
}
