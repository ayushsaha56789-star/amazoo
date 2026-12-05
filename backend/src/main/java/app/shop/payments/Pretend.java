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
    private final Map<String, Sent> refunds = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private volatile boolean down;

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
        return refunds.computeIfAbsent(reference, key -> new Sent("rfnd_pretend" + fresh(14), Sending.SENT));
    }

    @Override
    public Optional<Sent> askRefund(String payment, String reference) throws Trouble {
        unlessDown();
        return Optional.ofNullable(refunds.get(reference));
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
