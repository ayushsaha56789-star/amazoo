package app.shop.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import app.shop.coupon.Coupons.Coupon;
import app.shop.coupon.Coupons.State;
import app.shop.orders.Orders;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * The rules of coupons that need no database: what a coupon takes off, why it takes nothing, its rules and where it
 * stands in words, its days in India, and how a discount is shared out over the things of an order.
 */
class CouponsTests {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    /** Noon in India, on 6 December 2026. */
    private static final Instant NOW = Instant.parse("2026-12-06T06:30:00Z");
    /** Coupons without a limit of orders: those need no database to judge. */
    private final Coupons coupons = new Coupons(null, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aCodeAsTyped() {
        assertThat(Coupons.normal(" diwali 10 ")).isEqualTo("DIWALI10");
        assertThat(Coupons.wellFormed("ABCD")).isTrue();
        assertThat(Coupons.wellFormed("A1B2C3D4E5F6G7H8I9J0")).isTrue();
        assertThat(Coupons.wellFormed("ABC")).isFalse();
        assertThat(Coupons.wellFormed("A".repeat(21))).isFalse();
        assertThat(Coupons.wellFormed("DIWALI-10")).isFalse();
        assertThat(Coupons.wellFormed("diwali10")).isFalse();
    }

    @Test
    void aPercentIsRoundedDownToTheRupee() {
        var judged = coupons.judge(percent(10, null, "0"), new BigDecimal("1299"), null);
        assertThat(judged.counts()).isTrue();
        assertThat(judged.why()).isNull();
        assertThat(judged.off()).isEqualTo(new BigDecimal("129.00"));
        assertThat(coupons.judge(percent(10, null, "0"), new BigDecimal("999.99"), null).off())
                .isEqualTo(new BigDecimal("99.00"));
        assertThat(coupons.judge(percent(10, null, "0"), new BigDecimal("1300"), null).off())
                .isEqualTo(new BigDecimal("130.00"));
    }

    @Test
    void aPercentStopsAtItsMost() {
        assertThat(coupons.judge(percent(10, "200", "0"), new BigDecimal("5000"), null).off())
                .isEqualByComparingTo("200.00");
        assertThat(coupons.judge(percent(10, "200", "0"), new BigDecimal("1500"), null).off())
                .isEqualByComparingTo("150.00");
    }

    @Test
    void aCouponMadeWithPaiseTakesOffWholeRupeesToo() {
        assertThat(coupons.judge(flat("49.50", "100"), new BigDecimal("200"), null).off()).isEqualTo(new BigDecimal(
                "49.00"));
        assertThat(coupons.judge(percent(10, "199.99", "0"), new BigDecimal("5000"), null).off())
                .isEqualTo(new BigDecimal("199.00"));
        assertThat(coupons.rules(flat("49.50", "1000"))).isEqualTo("₹49 off, when your things come to ₹1,000 or more");
        assertThat(coupons.rules(percent(10, "199.99", "0"))).isEqualTo("10% off, up to ₹199");
        // the least the things cost is not taken off: it stays as it was made
        assertThat(coupons.judge(flat("49.50", "998.50"), new BigDecimal("998"), null).why())
                .isEqualTo("Add ₹0.50 more to use this coupon.");
    }

    @Test
    void neverMoreThanHalfOfTheThings() {
        assertThat(coupons.judge(flat("100", "0"), new BigDecimal("150"), null).off()).isEqualByComparingTo("75.00");
        assertThat(coupons.judge(percent(50, null, "0"), new BigDecimal("99.99"), null).off())
                .isEqualByComparingTo("49.00");
        assertThat(coupons.judge(flat("500", "0"), new BigDecimal("999"), null).off()).isEqualByComparingTo("499.00");
        assertThat(coupons.judge(flat("100", "200"), new BigDecimal("200"), null).off())
                .isEqualByComparingTo("100.00");
    }

    @Test
    void aMinimumSaysHowMuchMore() {
        var judged = coupons.judge(percent(10, null, "999"), new BigDecimal("500"), null);
        assertThat(judged.counts()).isFalse();
        assertThat(judged.off()).isEqualByComparingTo("0");
        assertThat(judged.why()).isEqualTo("Add ₹499 more to use this coupon.");
        assertThat(coupons.judge(percent(10, null, "999"), new BigDecimal("998.50"), null).why())
                .isEqualTo("Add ₹0.50 more to use this coupon.");
        assertThat(coupons.judge(percent(10, null, "999"), new BigDecimal("999"), null).off())
                .isEqualByComparingTo("99.00");
    }

    @Test
    void whenItTakesNothingOff() {
        assertThat(coupons.judge(percent(10, null, "0"), BigDecimal.ZERO, null).why())
                .isEqualTo("Add things to your cart to use this coupon.");
        assertThat(coupons.judge(percent(1, null, "0"), new BigDecimal("0.50"), null).why())
                .isEqualTo("This coupon takes nothing off these things.");
        // 1% of 99 is 99 paise: not a whole rupee
        assertThat(coupons.judge(percent(1, null, "0"), new BigDecimal("99"), null).why())
                .isEqualTo("This coupon takes nothing off these things.");
        assertThat(coupons.judge(percent(1, null, "0"), new BigDecimal("100"), null).off())
                .isEqualByComparingTo("1.00");
    }

    @Test
    void stoppedEndedOrNotStarted() {
        var stopped = with(percent(10, null, "0"), null, null, NOW.minus(Duration.ofHours(1)));
        assertThat(coupons.judge(stopped, new BigDecimal("500"), null).why())
                .isEqualTo("The coupon SAVE10 is not given any more.");

        var ended = with(percent(10, null, "0"), null, Coupons.endOf(LocalDate.of(2026, 12, 5)), null);
        assertThat(coupons.judge(ended, new BigDecimal("500"), null).why())
                .isEqualTo("The coupon SAVE10 ended on 5 December.");

        var lastYear = with(percent(10, null, "0"), null, Coupons.endOf(LocalDate.of(2025, 12, 31)), null);
        assertThat(coupons.judge(lastYear, new BigDecimal("500"), null).why())
                .isEqualTo("The coupon SAVE10 ended on 31 December 2025.");

        var later = with(percent(10, null, "0"), midnight(LocalDate.of(2026, 12, 10)), null, null);
        assertThat(coupons.judge(later, new BigDecimal("500"), null).why())
                .isEqualTo("The coupon SAVE10 starts on 10 December.");

        var lastDayToday = with(percent(10, null, "0"), null, Coupons.endOf(LocalDate.of(2026, 12, 6)), null);
        assertThat(coupons.judge(lastDayToday, new BigDecimal("500"), null).off()).isEqualByComparingTo("50.00");
    }

    @Test
    void theRulesInWords() {
        assertThat(coupons.rules(percent(10, null, "0"))).isEqualTo("10% off");
        assertThat(coupons.rules(flat("150", "0"))).isEqualTo("₹150 off");
        assertThat(coupons.rules(flat("50", "1000"))).isEqualTo("₹50 off, when your things come to ₹1,000 or more");

        var all = new Coupon(1, "SAVE10", 10, null, new BigDecimal("200"), new BigDecimal("999"),
                midnight(LocalDate.of(2026, 12, 10)), Coupons.endOf(LocalDate.of(2027, 1, 15)), 1, true, null, NOW);
        assertThat(coupons.rules(all)).isEqualTo("10% off, up to ₹200, when your things come to ₹999 or more, from 10"
                + " December, until 15 January 2027, for 1 order in all, one order of each mobile number");

        var many = new Coupon(1, "SAVE10", 10, null, null, BigDecimal.ZERO, NOW, Coupons.endOf(LocalDate.of(2026, 12,
                31)), 1500, false, null, NOW);
        assertThat(coupons.rules(many)).isEqualTo("10% off, until 31 December, for 1500 orders in all");
    }

    @Test
    void whereItStands() {
        assertThat(coupons.state(percent(10, null, "0"), 0)).isEqualTo(new State("On", true, true));

        var later = with(percent(10, null, "0"), midnight(LocalDate.of(2026, 12, 10)), null, null);
        assertThat(coupons.state(later, 0)).isEqualTo(new State("Starts on 10 December", false, true));

        var five = new Coupon(1, "SAVE10", 10, null, null, BigDecimal.ZERO, NOW.minus(Duration.ofDays(1)), null, 5,
                false, null, NOW);
        assertThat(coupons.state(five, 4)).isEqualTo(new State("On", true, true));
        assertThat(coupons.state(five, 5)).isEqualTo(new State("Used up", false, true));

        var ended = with(percent(10, null, "0"), null, Coupons.endOf(LocalDate.of(2026, 12, 5)), null);
        assertThat(coupons.state(ended, 0)).isEqualTo(new State("Ended on 5 December", false, false));

        var stopped = with(percent(10, null, "0"), null, Coupons.endOf(LocalDate.of(2026, 12, 5)),
                NOW.minus(Duration.ofHours(1)));
        assertThat(coupons.state(stopped, 0)).isEqualTo(new State("Stopped on 6 December", false, false));
    }

    @Test
    void itsDaysAreDaysInIndia() {
        assertThat(Coupons.endOf(LocalDate.of(2026, 12, 31))).isEqualTo(Instant.parse("2026-12-31T18:30:00Z"));
        var ends = with(percent(10, null, "0"), null, Coupons.endOf(LocalDate.of(2026, 12, 31)), null);
        assertThat(Coupons.lastDay(ends)).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(Coupons.lastDay(percent(10, null, "0"))).isNull();

        var later = with(percent(10, null, "0"), midnight(LocalDate.of(2026, 12, 10)), null, null);
        assertThat(Coupons.firstDay(later)).isEqualTo(LocalDate.of(2026, 12, 10));

        assertThat(coupons.today()).isEqualTo(LocalDate.of(2026, 12, 6));
        assertThat(coupons.startOf(LocalDate.of(2026, 12, 6))).isEqualTo(NOW);
        assertThat(coupons.startOf(LocalDate.of(2026, 12, 10))).isEqualTo(Instant.parse("2026-12-09T18:30:00Z"));
    }

    @Test
    void aDiscountIsSharedByWhatTheThingsCost() {
        assertThat(Coupons.share(money("100.00", "50.00"), new BigDecimal("30.00"))).containsExactlyElementsOf(
                money("20.00", "10.00"));
        assertThat(Coupons.share(money("333.33", "333.33", "333.34"), new BigDecimal("100.00")))
                .containsExactlyElementsOf(money("33.33", "33.33", "33.34"));
        assertThat(Coupons.share(money("10", "20"), BigDecimal.ZERO)).containsExactlyElementsOf(money("0.00", "0.00"));
    }

    @Test
    void aPaisaThatIsLeftGoesToTheLargestPartOfOne() {
        assertThat(Coupons.share(money("2.00", "1.00"), new BigDecimal("0.02"))).containsExactlyElementsOf(
                money("0.01", "0.01"));
        assertThat(Coupons.share(money("0.01", "0.01", "0.01"), new BigDecimal("0.02"))).containsExactlyElementsOf(
                money("0.01", "0.01", "0.00"));
        assertThat(Coupons.share(money("1.00", "1.00"), new BigDecimal("0.01"))).containsExactlyElementsOf(
                money("0.01", "0.00"));
    }

    @Test
    void theSharesAlwaysAddUp() {
        var sums = money("499.00", "1.50", "0.99", "2999.99", "75.25");
        var whole = sums.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        for (var off = BigDecimal.ZERO; off.compareTo(whole) <= 0; off = off.add(new BigDecimal("37.77"))) {
            var shares = Coupons.share(sums, off);
            assertThat(shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo(off);
            for (int i = 0; i < sums.size(); i++) {
                assertThat(shares.get(i)).isBetween(BigDecimal.ZERO, sums.get(i));
            }
        }
    }

    @Test
    void noShareOfMoreThanThereIs() {
        assertThatThrownBy(() -> Coupons.share(money("10.00"), new BigDecimal("10.01")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Coupons.share(money("10.00"), new BigDecimal("-0.01")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void whatGoesBackForSomeOfALineNeverComesToMoreThanWasPaid() {
        var line = new Orders.Line(1, "mug", "Mug", "Blue", "", "MUG-1", 3, new BigDecimal("100.00"), 7,
                new BigDecimal("10.00"));
        assertThat(line.off(3)).isEqualByComparingTo("10.00");
        assertThat(line.paid(3)).isEqualByComparingTo("290.00");
        assertThat(line.off(1)).isEqualByComparingTo("3.34");
        assertThat(line.paid(1)).isEqualByComparingTo("96.66");
        assertThat(line.off(2)).isEqualByComparingTo("6.67");
        assertThat(line.paid(2)).isEqualByComparingTo("193.33");
        assertThat(line.paid(1).add(line.paid(2))).isLessThanOrEqualTo(line.paid(3));

        var without = line.discounted(new BigDecimal("0.00"));
        assertThat(without.paid(1)).isEqualByComparingTo("100.00");
        assertThat(without.paid(3)).isEqualByComparingTo("300.00");
    }

    private static Coupon percent(int percent, @Nullable String most, String minItems) {
        return new Coupon(1, "SAVE10", percent, null, most == null ? null : new BigDecimal(most),
                new BigDecimal(minItems), NOW.minus(Duration.ofDays(1)), null, null, false, null,
                NOW.minus(Duration.ofDays(2)));
    }

    private static Coupon flat(String flat, String minItems) {
        return new Coupon(1, "SAVE10", null, new BigDecimal(flat), null, new BigDecimal(minItems),
                NOW.minus(Duration.ofDays(1)), null, null, false, null, NOW.minus(Duration.ofDays(2)));
    }

    /** The same coupon, starting, ending or stopped at another moment. */
    private static Coupon with(Coupon c, @Nullable Instant startsAt, @Nullable Instant endsAt,
            @Nullable Instant stoppedAt) {
        return new Coupon(c.id(), c.code(), c.percent(), c.flat(), c.most(), c.minItems(),
                startsAt == null ? c.startsAt() : startsAt, endsAt == null ? c.endsAt() : endsAt, c.uses(), c.once(),
                stoppedAt == null ? c.stoppedAt() : stoppedAt, c.madeAt());
    }

    private static Instant midnight(LocalDate day) {
        return day.atStartOfDay(INDIA).toInstant();
    }

    private static List<BigDecimal> money(String... sums) {
        var list = new ArrayList<BigDecimal>();
        for (var s : sums) {
            list.add(new BigDecimal(s));
        }
        return list;
    }
}
