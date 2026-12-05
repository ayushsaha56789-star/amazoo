package app.shop.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import app.shop.ShopTest;
import app.shop.orders.Orders;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.Role;
import app.shop.staff.SignedIn;
import app.shop.stock.Stock;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Paying orders online, with the pretend gateway, as on a laptop: the money confirms the order that waits; money that
 * comes too late, or a second time, goes back by itself; no more goes back than came; and nothing is lost while the
 * gateway cannot be reached. Every test uses numbers of its own and puts back the stock it changed.
 */
@ShopTest
class PaymentTests {

    private static final String MUG = "chai-mug-320-ml";
    private static final Pattern ORDER_CODE = Pattern.compile("(\\d{6}) is your .+ code to confirm your order\\..*");
    private static final Map<String, String> ADDRESS = Map.of("name", "Asha Rao", "house", "Flat 12, Lake View",
            "area", "Near the post office, MG Road", "city", "Bengaluru", "state", "Karnataka", "pin", "560001");

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Stock stock;

    @Autowired
    Orders orders;

    @Autowired
    Payments payments;

    @Autowired
    Gateway gateway;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    DailyMatch match;

    @Test
    void moneyOnlineConfirmsTheOrderThatWaits() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            long number = place(mug, 2);
            var back = back(number);
            assertThat(payments.on()).isTrue();
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.NOT_PAID);

            var asked = Instant.now();
            var started = payments.start(number, back);
            assertThat(started.url().toString())
                    .startsWith("http://localhost:4200/api/shop/payments/pretend/plink_pretend");
            assertThat(started.until()).isBetween(asked.plus(Payments.PAY_WITHIN).minusSeconds(30),
                    Instant.now().plus(Payments.PAY_WITHIN).plusSeconds(5));
            // a second tap on "Pay": the same link
            assertThat(payments.start(number, back)).isEqualTo(started);
            var paying = payments.standing(number);
            assertThat(paying.standing()).isEqualTo(Payments.PayStanding.PAYING);
            assertThat(paying.url()).isEqualTo(started.url());
            assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.WAITING);

            // the gateway's page, through the whole shop and its safety rules
            var path = started.url().getPath();
            var page = mvc.get().uri(path).exchange();
            assertThat(page).hasStatusOk();
            assertThat(page.getResponse().getHeader("Content-Security-Policy")).isEqualTo(PaymentsSecurity.POLICY);
            assertThat(page.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(text(page)).contains("Pretend payment", "Order " + Orders.shown(number));
            var paid = mvc.post().uri(path).param("do", "pay").exchange();
            assertThat(paid).hasStatusOk();
            assertThat(text(paid)).contains("No money moved");

            // the shopper's page asks again a few seconds later
            later(number);
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.PAID);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            // sold: the two stay off the shelf
            assertThat(left(mug)).isEqualTo(before - 2);
            assertThat(payment(order.id())).isEqualTo("online paid");
            assertThat(jdbc.sql("select amount from pay_in where order_id = :order and kept")
                    .param("order", order.id()).query(BigDecimal.class).single()).isEqualByComparingTo(order.total());
            // once paid, the shop no longer asks about it, and nothing goes back
            assertThat(jdbc.sql("select status || ' ' || coalesce(ask_at::text, 'never') from pay_link where order_id = :order")
                    .param("order", order.id()).query(String.class).single()).isEqualTo("paid never");
            assertThat(refunds(order.id())).isEmpty();
            refused(() -> payments.start(number, back), Payments.PAID);
        });
    }

    @Test
    void moneyForAnOrderThatEndedGoesBackByItself() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            int before = left(mug);
            long number = place(mug, 1);
            var link = link(payments.start(number, back(number)));
            // its time ends while the shopper is still on the gateway's page, and the money comes over an hour later:
            // too late to confirm it
            jdbc.sql("update orders set until = now() - interval '61 minutes' where number = :n")
                    .param("n", number).update();
            orders.lapse();
            assertThat(left(mug)).isEqualTo(before);
            refused(() -> payments.start(number, back(number)), Payments.NOT_WAITING);
            assertThat(pretend().pay(link)).isTrue();

            assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.GOING_BACK);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.LAPSED);
            assertThat(left(mug)).isEqualTo(before);
            assertThat(payment(order.id())).isEqualTo("online void");
            assertThat(refunds(order.id())).containsExactly("pending");

            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent");
            var refund = jdbc.sql("select * from refund where order_id = :order").param("order", order.id())
                    .query().singleRow();
            assertThat((BigDecimal) refund.get("amount")).isEqualByComparingTo(order.total());
            assertThat(refund.get("method")).isEqualTo("source");
            assertThat(refund.get("sent_to")).isEqualTo("upi");
            assertThat((String) refund.get("reference")).matches("R[A-Z2-9]{15}");
            assertThat((String) refund.get("gateway_refund")).startsWith("rfnd_pretend");
            assertThat(refund.get("sent_at")).isNotNull();
            assertThat(refund.get("trouble")).isNull();
            // the next sweep sends nothing more
            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent");
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.GOING_BACK);
        });
    }

    @Test
    void anOrderIsPaidOnceAndMoneyOnALinkThatWasCancelledGoesBack() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 1);
            var back = back(number);
            var first = link(payments.start(number, back));
            // under two minutes left on the first link: a tap on "Pay" cancels it, and makes a new one
            jdbc.sql("update pay_link set expires_at = now() + interval '1 minute' where link = :link")
                    .param("link", first).update();
            var second = link(payments.start(number, back));
            assertThat(second).isNotEqualTo(first);
            assertThat(status(first)).isEqualTo("cancelled");
            assertThat(pretend().pay(first)).isFalse();
            // the shopper was paying on the first link's page at that very moment: its money comes all the same
            assertThat(pretend().payAnyway(first)).isTrue();
            assertThat(pretend().pay(second)).isTrue();

            assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.PAID);
            var order = orders.withNumber(number).orElseThrow();
            assertThat(order.status()).isEqualTo(Orders.Status.CONFIRMED);
            assertThat(refunds(order.id())).isEmpty();

            // the gateway says by itself that the first link was paid: the next sweep asks, and sends that money back
            var event = "evt_" + UUID.randomUUID().toString().replace("-", "");
            payments.heard(event, "payment_link.paid", first);
            payments.sweep(soon());
            assertThat(status(first)).isEqualTo("paid");
            assertThat(jdbc.sql("select kept from pay_in where order_id = :order order by id")
                    .param("order", order.id()).query(Boolean.class).list()).containsExactlyInAnyOrder(true, false);
            assertThat(refunds(order.id())).containsExactly("sent");
            assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.PAID);
            assertThat(payment(order.id())).isEqualTo("online paid");

            // the same message again is taken once: the link is not asked about again
            payments.heard(event, "payment_link.paid", first);
            assertThat(jdbc.sql("select ask_at is null from pay_link where link = :link").param("link", first)
                    .query(Boolean.class).single()).isTrue();
            assertThat(jdbc.sql("select count(*) from pay_event where id = :event").param("event", event)
                    .query(Integer.class).single()).isOne();
        });
    }

    @Test
    void noMoreGoesBackThanCameAndOnlyWhatWasPaidOnline() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 2);
            payOnline(number);
            var order = orders.withNumber(number).orElseThrow();
            var total = order.total();
            var some = new BigDecimal("100.00");
            var rest = total.subtract(some);

            payments.giveBack(number, some, null, null);
            refused(() -> payments.giveBack(number, rest.add(new BigDecimal("0.01")), null, null), Payments.TOO_MUCH);
            payments.giveBack(number, rest, null, null);
            refused(() -> payments.giveBack(number, new BigDecimal("0.01"), null, null), Payments.TOO_MUCH);
            assertThatThrownBy(() -> payments.giveBack(number, BigDecimal.ZERO, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> payments.giveBack(number, new BigDecimal("1.005"), null, null))
                    .isInstanceOf(IllegalArgumentException.class);

            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent", "sent");
            assertThat(jdbc.sql("select sum(amount) from refund where order_id = :order").param("order", order.id())
                    .query(BigDecimal.class).single()).isEqualByComparingTo(total);
            assertThat(jdbc.sql("select count(distinct gateway_refund) from refund where order_id = :order")
                    .param("order", order.id()).query(Integer.class).single()).isEqualTo(2);

            // an order to pay at the door: nothing of it goes back through the gateway
            long cash = placeCash(mug, 1);
            refused(() -> payments.giveBack(cash, new BigDecimal("10.00"), null, null), Payments.NOT_ONLINE);
            assertThatThrownBy(() -> payments.giveBack(1, new BigDecimal("10.00"), null, null))
                    .isInstanceOf(NotFound.class);
        });
    }

    @Test
    void nothingIsLostWhileTheGatewayCannotBeReached() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 1);
            var back = back(number);
            var order = orders.withNumber(number).orElseThrow();
            try {
                pretend().down(true);
                refused(() -> payments.start(number, back), Payments.NOT_NOW);
                assertThat(statuses(order.id())).containsExactly("failed");

                pretend().down(false);
                var link = link(payments.start(number, back));
                assertThat(statuses(order.id())).containsExactly("open", "failed");
                assertThat(pretend().pay(link)).isTrue();

                // the gateway took the money, and then cannot be reached: the order waits for the next ask
                pretend().down(true);
                assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.PAYING);
                payments.sweep(soon());
                assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.WAITING);

                // a minute later it can be reached again, and the sweep asks
                pretend().down(false);
                jdbc.sql("update pay_link set ask_at = now() where link = :link").param("link", link).update();
                payments.sweep(soon());
                assertThat(orders.withNumber(number).orElseThrow().status()).isEqualTo(Orders.Status.CONFIRMED);
                assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.PAID);
                assertThat(refunds(order.id())).isEmpty();
            } finally {
                pretend().down(false);
            }
        });
    }

    @Test
    void onlyAnOrderThatWaitsIsPaidAndNotTooOften() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            assertThatThrownBy(() -> payments.start(1, URI.create("http://localhost:4200/pay/1"))).isInstanceOf(NotFound.class);
            assertThatThrownBy(() -> payments.standing(1)).isInstanceOf(NotFound.class);

            long number = place(mug, 1);
            payments.start(number, back(number));
            var order = orders.withNumber(number).orElseThrow();
            jdbc.sql("update pay_link set try = :tries, status = 'cancelled', ask_at = null where order_id = :order")
                    .param("tries", Payments.TRIES).param("order", order.id()).update();
            refused(() -> payments.start(number, back(number)), Payments.TOO_OFTEN);
            assertThat(statuses(order.id())).containsExactly("cancelled");

            // the database never waits for the gateway
            var tx = new TransactionTemplate(transactions);
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> payments.start(number, back(number))))
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> payments.sweep(soon())))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void twoAskingAtOnceSendBackNoMoreThanCame() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 2);
            payOnline(number);
            var order = orders.withNumber(number).orElseThrow();
            var most = order.total().subtract(new BigDecimal("1.00"));
            var pool = Executors.newFixedThreadPool(2);
            var tries = new ArrayList<Future<?>>();
            try {
                // the payment is held, so that both start before either has written anything down
                new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    jdbc.sql("select id from pay_in where order_id = :order for update").param("order", order.id())
                            .query(Long.class).list();
                    for (int i = 0; i < 2; i++) {
                        tries.add(pool.submit(() -> payments.giveBack(number, most, null, null)));
                    }
                    waitingForTheLock(2);
                });
                // let go: one sends it back, and the other then sees that and is refused
                var refused = 0;
                for (var one : tries) {
                    try {
                        one.get(30, TimeUnit.SECONDS);
                    } catch (ExecutionException e) {
                        assertThat(e.getCause()).isInstanceOf(Refused.class).hasMessage(Payments.TOO_MUCH);
                        refused++;
                    }
                }
                assertThat(refused).isOne();
                assertThat(refunds(order.id())).containsExactly("pending");
            } catch (InterruptedException | TimeoutException e) {
                throw new AssertionError(e);
            } finally {
                pool.shutdownNow();
            }
            payments.sweep(soon());
            assertThat(refunds(order.id())).containsExactly("sent");
        });
    }

    @Test
    void aRefundTheGatewaySaysNoToWaitsAndIsTriedAgainEveryHour() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 1);
            payOnline(number);
            var order = orders.withNumber(number).orElseThrow();
            try {
                pretend().refuse("The balance is too low for this refund.");
                payments.giveBack(number, new BigDecimal("10.00"), null, null);
                payments.sweep(soon());
                // it waits, with the gateway's reason for a person to see
                assertThat(refunds(order.id())).containsExactly("pending");
                var waiting = refundIds(order.id()).getFirst();
                assertThat(stuck(waiting)).hasValueSatisfying(stuck -> {
                    assertThat(stuck.failed()).isFalse();
                    assertThat(stuck.trouble()).isEqualTo("The balance is too low for this refund.");
                    assertThat(stuck.number()).isEqualTo(number);
                    assertThat(stuck.amount()).isEqualByComparingTo("10.00");
                });
                // and is not sent again within the hour, also once the gateway would take it
                pretend().refuse(null);
                payments.sweep(soon());
                assertThat(refunds(order.id())).containsExactly("pending");

                // an hour later it goes, with the same number of the shop's
                var reference = reference(waiting);
                hourLater(waiting);
                payments.sweep(soon());
                assertThat(refunds(order.id())).containsExactly("sent");
                assertThat(reference(waiting)).isEqualTo(reference);
                assertThat(stuck(waiting)).isEmpty();
                assertThat(jdbc.sql("select trouble is null from refund where id = :id").param("id", waiting)
                        .query(Boolean.class).single()).isTrue();
            } finally {
                pretend().refuse(null);
            }
        });
    }

    @Test
    void aRefundStillRefusedAfterThreeDaysHasFailedAndIsSentAgainOnce() {
        long mug = variant(MUG);
        keeping(List.of(mug), () -> {
            long number = place(mug, 1);
            payOnline(number);
            var order = orders.withNumber(number).orElseThrow();
            long staff = SignedIn.account(SignedIn.as(jdbc, Role.MONEY));
            try {
                pretend().refuse("This payment cannot be refunded just now.");
                payments.giveBack(number, new BigDecimal("20.00"), null, null);
                var first = refundIds(order.id()).getFirst();
                jdbc.sql("update refund set made_at = made_at - interval '4 days' where id = :id").param("id", first)
                        .update();
                payments.sweep(soon());
                assertThat(refunds(order.id())).containsExactly("failed");
                assertThat(stuck(first)).hasValueSatisfying(stuck -> {
                    assertThat(stuck.failed()).isTrue();
                    assertThat(stuck.trouble()).isEqualTo("This payment cannot be refunded just now.");
                });
                // what failed does not count: it can still go back
                assertThat(jdbc.sql("""
                        select coalesce(sum(amount), 0) from refund where order_id = :order and status <> 'failed'
                        """).param("order", order.id()).query(BigDecimal.class).single()).isZero();

                pretend().refuse(null);
                var again = payments.again(first, staff);
                assertThat(again.id()).isNotEqualTo(first);
                assertThat(again.failed()).isFalse();
                assertThat(again.trouble()).isNull();
                assertThat(again.amount()).isEqualByComparingTo("20.00");
                assertThat(again.reference()).isNotEqualTo(reference(first)).matches("R[A-Z0-9]{15}");
                assertThat(again.orderId()).isEqualTo(order.id());
                assertThat(stuck(first)).isEmpty();
                assertThat(jdbc.sql("select replaced_by from refund where id = :id").param("id", first)
                        .query(Long.class).single()).isEqualTo(again.id());
                assertThat(jdbc.sql("select made_by from refund where id = :id").param("id", again.id())
                        .query(Long.class).single()).isEqualTo(staff);

                // once only, and only what failed
                refused(() -> payments.again(first, staff), Payments.SENT_AGAIN);
                refused(() -> payments.again(again.id(), staff), Payments.NOT_FAILED);
                assertThatThrownBy(() -> payments.again(Long.MAX_VALUE, staff)).isInstanceOf(NotFound.class)
                        .hasMessage(Payments.NO_REFUND);

                payments.sweep(soon());
                assertThat(refunds(order.id())).containsExactly("failed", "sent");
            } finally {
                pretend().refuse(null);
            }
        });
    }

    @Test
    void theGatewaysDoorsAreTheirOwn() throws Exception {
        // Razorpay's door is shut while the shop pretends
        var hook = mvc.post().uri("/api/shop/payments/razorpay").contentType(MediaType.APPLICATION_JSON)
                .content("{\"event\":\"payment_link.paid\"}").exchange();
        assertThat(hook).hasStatus(HttpStatus.NOT_FOUND);
        // and nothing else is open here
        assertThat(mvc.get().uri("/api/shop/payments/razorpay").exchange().getResponse().getStatus()).isIn(401, 403);
        assertThat(mvc.get().uri("/api/shop/payments/links").exchange().getResponse().getStatus()).isIn(401, 403);
        assertThat(mvc.delete().uri("/api/shop/payments/pretend/plink_pretendABCDEFGHJKLMNP").exchange()
                .getResponse().getStatus()).isIn(401, 403);
        // a link the pretend gateway does not know
        var gone = mvc.get().uri("/api/shop/payments/pretend/plink_pretendNOSUCHLINK00").exchange();
        assertThat(gone).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(gone.getResponse().getContentAsString()).contains("No such payment");
    }

    @Test
    void theDayIsMatchedWithTheGatewayAndWhatDiffersWaitsForAPerson() {
        long mug = variant(MUG);
        long staff = SignedIn.account(SignedIn.as(jdbc, Role.MONEY));
        keeping(List.of(mug), () -> {
            // paid online: one as it should be, one the gateway forgets, and one the shop has of another amount
            long fine = place(mug, 1);
            long forgotten = place(mug, 1);
            long other = place(mug, 1);
            for (var number : List.of(fine, forgotten, other)) {
                payOnline(number);
            }
            var finePayment = paidOn(fine);
            var forgottenPayment = paidOn(forgotten);
            var otherPayment = paidOn(other);
            // and one the shop never had: paid on a link made by hand on the gateway's own website
            var stranger = paidByHand(new BigDecimal("123.00"));
            var day = LocalDate.ofInstant(paidAt(forgottenPayment), DailyMatch.INDIA);
            var today = day.plusDays(1);
            var amountPutRight = new boolean[1];
            Long refund = null;
            try {
                pretend().forget(forgottenPayment);
                jdbc.sql("update pay_in set amount = amount - 1 where payment = :payment")
                        .param("payment", otherPayment).update();

                var first = match.match(day, today);
                assertThat(first.day()).isEqualTo(day);
                assertThat(first.gateway()).isEqualTo("pretend");
                assertThat(first.open()).isGreaterThanOrEqualTo(3);
                assertThat(differences(finePayment)).isZero();
                var notThere = opened(forgottenPayment).orElseThrow();
                assertThat(notThere.kind()).isEqualTo(DailyMatch.Mismatch.NOT_THERE);
                assertThat(notThere.refund()).isFalse();
                assertThat(notThere.day()).isEqualTo(day);
                assertThat(notThere.number()).isEqualTo(forgotten);
                assertThat(notThere.shop()).isEqualByComparingTo(total(forgotten));
                assertThat(notThere.theirs()).isNull();
                var amount = opened(otherPayment).orElseThrow();
                assertThat(amount.kind()).isEqualTo(DailyMatch.Mismatch.AMOUNT);
                assertThat(amount.number()).isEqualTo(other);
                assertThat(amount.shop()).isEqualByComparingTo(total(other).subtract(BigDecimal.ONE));
                assertThat(amount.theirs()).isEqualByComparingTo(total(other));
                var notHere = opened(stranger).orElseThrow();
                assertThat(notHere.kind()).isEqualTo(DailyMatch.Mismatch.NOT_HERE);
                assertThat(notHere.orderId()).isNull();
                assertThat(notHere.number()).isNull();
                assertThat(notHere.shop()).isNull();
                assertThat(notHere.theirs()).isEqualByComparingTo("123.00");
                // the day, as the page shows it, with what is still open
                assertThat(match.days(day, day)).filteredOn(matched -> matched.gateway().equals("pretend"))
                        .singleElement().satisfies(matched -> assertThat(matched.open()).isGreaterThanOrEqualTo(3));

                // matched again: a difference that is gone closes by itself, and one still there stays open, the same
                jdbc.sql("update pay_in set amount = amount + 1 where payment = :payment")
                        .param("payment", otherPayment).update();
                amountPutRight[0] = true;
                var second = match.match(day, today);
                assertThat(standing(otherPayment)).isEqualTo("amount closed: " + DailyMatch.GONE);
                assertThat(opened(forgottenPayment).orElseThrow().id()).isEqualTo(notThere.id());
                assertThat(opened(stranger).orElseThrow().id()).isEqualTo(notHere.id());

                // a person closes one, with the reason; it stays closed when the day is matched again
                refused(() -> match.close(notHere.id(), " \n ", staff), "Please write why.");
                var closed = match.close(notHere.id(), "  Paid on a link made by hand\n on the gateway's website. ", staff);
                assertThat(closed.id()).isEqualTo(notHere.id());
                var why = "not_here closed by " + staff + ": Paid on a link made by hand on the gateway's website.";
                assertThat(standing(stranger)).isEqualTo(why);
                refused(() -> match.close(notHere.id(), "Again.", staff), DailyMatch.CLOSED);
                assertThatThrownBy(() -> match.close(Long.MAX_VALUE, "Nothing.", staff)).isInstanceOf(NotFound.class)
                        .hasMessage(DailyMatch.NO_SUCH);
                // the gateway pays money into the bank, less its fees
                pretend().settle(new BigDecimal("100.00"), new BigDecimal("2.36"), paidAt(forgottenPayment));
                var third = match.match(day, today);
                assertThat(standing(stranger)).isEqualTo(why);
                assertThat(opened(forgottenPayment)).isPresent();
                assertThat(third.settled().subtract(second.settled())).isEqualByComparingTo("100.00");
                assertThat(third.fees().subtract(second.fees())).isEqualByComparingTo("2.36");
                match.close(notThere.id(), "The gateway lost it: its support was asked.", staff);
                assertThat(opened(forgottenPayment)).isEmpty();

                // a refund the shop has of another amount than the gateway
                long order = orders.withNumber(fine).orElseThrow().id();
                payments.giveBack(fine, new BigDecimal("10.00"), null, null);
                payments.sweep(soon());
                assertThat(refunds(order)).containsExactly("sent");
                refund = refundIds(order).getFirst();
                var sent = jdbc.sql("select gateway_refund from refund where id = :id").param("id", refund)
                        .query(String.class).single();
                jdbc.sql("update refund set amount = amount - 1 where id = :id").param("id", refund).update();
                match.match(day, today);
                var differs = opened(sent).orElseThrow();
                assertThat(differs.refund()).isTrue();
                assertThat(differs.kind()).isEqualTo(DailyMatch.Mismatch.AMOUNT);
                assertThat(differs.number()).isEqualTo(fine);
                assertThat(differs.shop()).isEqualByComparingTo("9.00");
                assertThat(differs.theirs()).isEqualByComparingTo("10.00");
                jdbc.sql("update refund set amount = amount + 1 where id = :id").param("id", refund).update();
                refund = null;
                match.match(day, today);
                assertThat(standing(sent)).isEqualTo("amount closed: " + DailyMatch.GONE);

                // only a day that is over, of the last year, and never while the gateway cannot be asked
                refused(() -> match.match(today, today), DailyMatch.NOT_OVER);
                refused(() -> match.match(day.minusYears(1).minusDays(1), day), DailyMatch.TOO_OLD);
                pretend().down(true);
                try {
                    assertThatThrownBy(() -> match.match(day, today)).isInstanceOf(Refused.class)
                            .hasMessageStartingWith("The gateway could not be asked just now.");
                } finally {
                    pretend().down(false);
                }
                // the database never waits for the gateway
                assertThatThrownBy(() -> new TransactionTemplate(transactions)
                        .executeWithoutResult(status -> match.match(day, today)))
                        .isInstanceOf(IllegalStateException.class);
            } finally {
                pretend().forget(stranger);
                if (!amountPutRight[0]) {
                    jdbc.sql("update pay_in set amount = amount + 1 where payment = :payment")
                            .param("payment", otherPayment).update();
                }
                if (refund != null) {
                    jdbc.sql("update refund set amount = amount + 1 where id = :id").param("id", refund).update();
                }
            }
        });
    }

    /**
     * Runs a test and puts the stock of these things back as it was: the orders that still wait lapse first, so that
     * what they hold is given back before the stock is set.
     */
    private void keeping(List<Long> variants, Runnable test) {
        var before = stock.left(variants);
        try {
            test.run();
        } finally {
            jdbc.sql("update orders set until = now() - interval '1 second' where status = 'waiting'").update();
            while (orders.lapse() > 0) {
                // until none waits
            }
            before.forEach(stock::set);
        }
    }

    private Pretend pretend() {
        return (Pretend) gateway;
    }

    /**
     * Places an order of a thing from a browser of its own, as a guest, to be paid online, and types the code texted to
     * its number, as money confirms an order only once its number was checked: gives the order's number.
     */
    private long place(long variant, int quantity) {
        var browser = new Browser();
        var phone = phone();
        var shown = placed(browser, variant, quantity, phone, "ONLINE");
        assertThat(read(browser.confirm(shown, code(phone))).get("checked").asBoolean()).isTrue();
        return Long.parseLong(shown.replace("-", ""));
    }

    /** Places an order of a thing from a browser of its own, as a guest, to be paid in cash at the door. */
    private long placeCash(long variant, int quantity) {
        return Long.parseLong(placed(new Browser(), variant, quantity, phone(), "CASH").replace("-", ""));
    }

    /** "Place order" for this many of a thing, paid as "pay" says: the order waits. Gives its number as shown. */
    private String placed(Browser browser, long variant, int quantity, String phone, String pay) {
        browser.put(variant, quantity);
        var form = form(browser.cart(), phone);
        form.put("pay", pay);
        var placed = read(browser.place(form));
        assertThat(placed.get("status").asString()).isEqualTo("WAITING");
        return placed.get("number").asString();
    }

    /** The newest code to confirm an order that was texted to a phone, from the laptop's test inbox. */
    private String code(String phone) {
        return read(mvc.get().uri("/api/shop/test-inbox").param("phone", phone).exchange()).get("texts")
                .valueStream().map(text -> ORDER_CODE.matcher(text.get("body").asString())).filter(Matcher::matches)
                .findFirst().map(m -> m.group(1))
                .orElseThrow(() -> new AssertionError("No code came to " + phone + "."));
    }

    /** Pays an order on the pretend gateway, as its shopper does, and sees it paid. */
    private void payOnline(long number) {
        var link = link(payments.start(number, back(number)));
        assertThat(pretend().pay(link)).isTrue();
        assertThat(payments.standing(number).standing()).isEqualTo(Payments.PayStanding.PAID);
    }

    /** The shop's page the gateway sends the shopper back to. */
    private static URI back(long number) {
        return URI.create("http://localhost:4200/pay/" + Orders.shown(number));
    }

    /** The gateway's number of the link a shopper pays on. */
    private static String link(Payments.Started started) {
        var path = started.url().getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** As if a few seconds went by since the shop last asked about the order's links: the shopper's page asks again. */
    private void later(long number) {
        jdbc.sql("""
                update pay_link set asked_at = asked_at - interval '5 seconds'
                 where asked_at is not null and order_id = (select id from orders where number = :n)
                """)
                .param("n", number).update();
    }

    private static Instant soon() {
        return Instant.now().plusSeconds(20);
    }

    private String status(String link) {
        return jdbc.sql("select status from pay_link where link = :link").param("link", link)
                .query(String.class).single();
    }

    /** How the tries to pay an order stand, the newest first. */
    private List<String> statuses(long order) {
        return jdbc.sql("select status from pay_link where order_id = :order order by try desc")
                .param("order", order).query(String.class).list();
    }

    private List<String> refunds(long order) {
        return jdbc.sql("select status from refund where order_id = :order order by id")
                .param("order", order).query(String.class).list();
    }

    /** How the order is paid, and how that stands: "cash due", "online paid", ... */
    private String payment(long order) {
        return jdbc.sql("select method || ' ' || status from payment where order_id = :order")
                .param("order", order).query(String.class).single();
    }

    /** Waits until so many wait for a lock on a payment. */
    private void waitingForTheLock(int many) {
        var until = Instant.now().plusSeconds(20);
        while (true) {
            // within a transaction the database keeps telling what it told first of the others, unless asked anew
            jdbc.sql("select pg_stat_clear_snapshot()").query((rs, n) -> n).list();
            if (jdbc.sql("""
                    select count(*) from pg_stat_activity
                     where wait_event_type = 'Lock' and query like '%from pay_in%for update%'
                    """).query(Integer.class).single() >= many) {
                return;
            }
            if (Instant.now().isAfter(until)) {
                throw new AssertionError("Nobody waits for the payment");
            }
            LockSupport.parkNanos(10_000_000);
        }
    }

    private List<Long> refundIds(long order) {
        return jdbc.sql("select id from refund where order_id = :order order by id")
                .param("order", order).query(Long.class).list();
    }

    private String reference(long refund) {
        return jdbc.sql("select reference from refund where id = :id").param("id", refund).query(String.class).single();
    }

    /** A refund as the page of refunds that need a person shows it, if it is there. */
    private java.util.Optional<Payments.Stuck> stuck(long refund) {
        return payments.stuck(10_000).stream().filter(stuck -> stuck.id() == refund).findFirst();
    }

    /** As if an hour went by since the shop last tried to send a refund. */
    private void hourLater(long refund) {
        jdbc.sql("update refund set asked_at = asked_at - interval '61 minutes' where id = :id").param("id", refund)
                .update();
    }

    /** The gateway's number of the money that came for an order. */
    private String paidOn(long number) {
        return jdbc.sql("select i.payment from pay_in i join orders o on o.id = i.order_id where o.number = :number")
                .param("number", number).query(String.class).single();
    }

    /** When the gateway took a payment. */
    private Instant paidAt(String payment) {
        return jdbc.sql("select paid_at from pay_in where payment = :payment").param("payment", payment)
                .query(OffsetDateTime.class).single().toInstant();
    }

    /** Money paid on a link a person made on the gateway's own website, which the shop never had: its number. */
    private String paidByHand(BigDecimal amount) {
        try {
            var made = pretend().make(new Gateway.NewLink("000000001-1-ABCDEF", "000-000-001", amount,
                    "A link made on the gateway's website", "Asha Rao", "+919800000001", soon(),
                    URI.create("http://localhost:4200/")));
            assertThat(pretend().pay(made.link())).isTrue();
            return pretend().link(made.link()).orElseThrow().payments().getFirst().payment();
        } catch (Gateway.Trouble e) {
            throw new AssertionError(e);
        }
    }

    private BigDecimal total(long number) {
        return orders.withNumber(number).orElseThrow().total();
    }

    /** The open difference of a payment or refund, as the page shows it, if there is one. */
    private java.util.Optional<DailyMatch.Difference> opened(String what) {
        return match.open(10_000).stream().filter(difference -> difference.what().equals(what)).findFirst();
    }

    /** How many differences were ever found of a payment or refund. */
    private int differences(String what) {
        return jdbc.sql("select count(*) from pay_difference where what = :what").param("what", what)
                .query(Integer.class).single();
    }

    /** How the difference of a payment or refund stands: "amount open", "not_here closed by 12: ...". */
    private String standing(String what) {
        return jdbc.sql("""
                select kind || ' ' || case when closed_at is null then 'open'
                                           when closed_by is null then 'closed: ' || reason
                                           else 'closed by ' || closed_by || ': ' || reason end
                  from pay_difference where what = :what
                """).param("what", what).query(String.class).single();
    }

    private int left(long variant) {
        return stock.left(List.of(variant)).getOrDefault(variant, 0);
    }

    /** "Place order" for a cart as the page showed it: its version and total, a new key, a phone and the address. */
    private static Map<String, @Nullable Object> form(JsonNode cart, String phone) {
        var form = new LinkedHashMap<String, @Nullable Object>();
        form.put("key", UUID.randomUUID().toString());
        form.put("version", cart.get("version").asInt());
        form.put("total", cart.get("total").get("door").asString());
        form.put("phone", phone);
        form.putAll(ADDRESS);
        return form;
    }

    /** A number of its own for each order: ten digits, from 9. */
    private static String phone() {
        return "9%09d".formatted(ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    /** The first kind of a product. */
    private long variant(String slug) {
        return read(mvc.get().uri("/api/shop/products/" + slug).exchange()).get("choices").get(0).get("id").asLong();
    }

    private JsonNode read(MvcTestResult answer) {
        assertThat(answer).hasStatusOk();
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private static String text(MvcTestResult answer) {
        try {
            return answer.getResponse().getContentAsString();
        } catch (java.io.UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    private static void refused(ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(Refused.class).hasMessage(message);
    }

    /** A browser of its own on the laptop: it sends the cookies it was given, and keeps those it gets. */
    private final class Browser {

        private final Map<String, Cookie> cookies = Collections.synchronizedMap(new LinkedHashMap<>());

        MvcTestResult send(MockMvcTester.MockMvcRequestBuilder request) {
            for (var cookie : List.copyOf(cookies.values())) {
                request = request.cookie(cookie);
            }
            var answer = request.with(r -> {
                r.setRemoteAddr("127.0.0.1");
                return r;
            }).exchange();
            for (var cookie : answer.getResponse().getCookies()) {
                if (cookie.getMaxAge() == 0) {
                    cookies.remove(cookie.getName());
                } else {
                    cookies.put(cookie.getName(), cookie);
                }
            }
            return answer;
        }

        JsonNode put(long variant, int quantity) {
            return read(send(mvc.put().uri("/api/shop/cart/" + variant).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("quantity", quantity, "key", UUID.randomUUID())))));
        }

        JsonNode cart() {
            return read(send(mvc.get().uri("/api/shop/cart")));
        }

        MvcTestResult place(Map<String, @Nullable Object> form) {
            return send(mvc.post().uri("/api/shop/orders").contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(form)));
        }

        MvcTestResult confirm(String shown, String code) {
            return send(mvc.post().uri("/api/shop/orders/" + shown + "/confirm")
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("code", code))));
        }
    }
}
