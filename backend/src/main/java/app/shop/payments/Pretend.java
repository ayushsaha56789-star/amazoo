package app.shop.payments;

import java.math.BigDecimal;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jspecify.annotations.Nullable;

/**
 * A gateway that only pretends, for a laptop and the test website: its page is on this server, and a button there
 * "pays". No money moves. It forgets everything when the server stops. The shop does not start with it while
 * Razorpay's keys are set, nor anywhere but on a laptop or with the sample shop (the profiles local and samples).
 */
final class Pretend implements Gateway {

    private static final String DIGITS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";

    /** A link of the pretend gateway, with the payments made on it. */
    record Link(String id, NewLink asked, URI url, State state, List<Taken> payments) {

        boolean over() {
            return state == State.OPEN && Instant.now().isAfter(asked.expires());
        }

        Link with(State now, List<Taken> paid) {
            return new Link(id, asked, url, now, List.copyOf(paid));
        }
    }

    private final Map<String, Link> links = new ConcurrentHashMap<>();
    /** The refunds it made, by the shop's own number of each. */
    private final Map<String, Gave> refunds = new ConcurrentHashMap<>();
    private final List<Settled> settlements = new CopyOnWriteArrayList<>();
    private final SecureRandom random = new SecureRandom();
    private volatile boolean down;
    private volatile @Nullable String refusing;

    @Override
    public String name() {
        return "pretend";
    }

    @Override
    public Made make(NewLink link) throws Trouble {
        unlessDown();
        var id = "plink_pretend" + fresh(14);
        var url = link.back().resolve("/api/shop/payments/pretend/" + id);
        links.put(id, new Link(id, link, url, State.OPEN, List.of()));
        return new Made(id, url);
    }

    @Override
    public Asked ask(String id) throws Trouble {
        unlessDown();
        var link = links.computeIfPresent(id, (key, now) -> now.over() ? now.with(State.EXPIRED, now.payments()) : now);
        if (link == null) {
            // it forgets its links when the server stops: such a link was never paid here, and is over
            return new Asked(State.EXPIRED, List.of());
        }
        return new Asked(link.state(), link.payments());
    }

    @Override
    public boolean cancel(String id) throws Trouble {
        unlessDown();
        var link = links.computeIfPresent(id,
                (key, now) -> now.state() == State.OPEN && !now.over() ? now.with(State.CANCELLED, now.payments()) : now);
        return link != null && link.state() == State.CANCELLED;
    }

    @Override
    public Sent refund(String payment, BigDecimal amount, String reference) throws Trouble {
        unlessDown();
        var no = refusing;
        if (no != null) {
            throw new Trouble(400, no);
        }
        var gave = refunds.computeIfAbsent(reference,
                key -> new Gave("rfnd_pretend" + fresh(14), payment, amount, Sending.SENT, Instant.now()));
        return new Sent(gave.refund(), gave.sending());
    }

    @Override
    public Optional<Sent> askRefund(String payment, String reference) throws Trouble {
        unlessDown();
        return Optional.ofNullable(refunds.get(reference)).map(gave -> new Sent(gave.refund(), gave.sending()));
    }

    @Override
    public Day day(Instant from, Instant to) throws Trouble {
        unlessDown();
        var paid = links.values().stream().flatMap(link -> link.payments().stream())
                .filter(payment -> payment.captured() && within(payment.at(), from, to)).toList();
        var gave = refunds.values().stream().filter(refund -> within(refund.at(), from, to)).toList();
        var settled = settlements.stream().filter(settlement -> within(settlement.at(), from, to)).toList();
        return new Day(paid, gave, settled);
    }

    /** A link, as its page shows it. */
    Optional<Link> link(String id) {
        return Optional.ofNullable(links.get(id));
    }

    /** "Pays" a link that can still be paid; false when it cannot. */
    boolean pay(String id) {
        return take(id, true, false);
    }

    /** A try to pay that fails, as when a bank says no: the link can still be paid. */
    boolean fail(String id) {
        return take(id, false, false);
    }

    /**
     * Pays a link even when it was cancelled or its time is over: as when a shopper was in the middle of paying on
     * Razorpay's page while the shop cancelled the link. Only for the tests.
     */
    boolean payAnyway(String id) {
        return take(id, true, true);
    }

    /** Whether the gateway cannot be reached: only for the tests. */
    void down(boolean down) {
        this.down = down;
    }

    /** Says no to every new refund, with this reason, as when the shop's balance is too low: only for the tests. */
    void refuse(@Nullable String why) {
        this.refusing = why;
    }

    /** "Pays" money into the shop's bank, less its fees: only for the tests. */
    void settle(BigDecimal amount, BigDecimal fees, Instant at) {
        settlements.add(new Settled("setl_pretend" + fresh(14), amount, fees, at));
    }

    /** Forgets a payment, as if it had never come: only for the tests. */
    void forget(String payment) {
        links.replaceAll((key, now) -> now.with(now.state(),
                now.payments().stream().filter(taken -> !taken.payment().equals(payment)).toList()));
    }

    private boolean take(String id, boolean captured, boolean anyway) {
        var done = new boolean[1];
        links.computeIfPresent(id, (key, now) -> {
            if (!anyway && (now.state() != State.OPEN || now.over())) {
                return now;
            }
            done[0] = true;
            var paid = new ArrayList<>(now.payments());
            paid.add(new Taken("pay_pretend" + fresh(14), "upi", now.asked().amount(), captured, Instant.now()));
            return now.with(captured ? State.PAID : now.state(), paid);
        });
        return done[0];
    }

    private static boolean within(Instant at, Instant from, Instant to) {
        return !at.isBefore(from) && at.isBefore(to);
    }

    private void unlessDown() throws Trouble {
        if (down) {
            throw new Trouble("The pretend gateway is down, as the test asked.");
        }
    }

    private String fresh(int length) {
        var out = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            out.append(DIGITS.charAt(random.nextInt(DIGITS.length())));
        }
        return out.toString();
    }
}
