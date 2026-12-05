package app.shop.payments;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * A payment gateway: it makes a link for each try to pay an order, which the shopper pays on the gateway's own page,
 * says what was paid on a link, and sends money back to where it came from. Amounts are in rupees, with paise.
 */
interface Gateway {

    /** Its name, as the tables keep it: razorpay or pretend. */
    String name();

    /** Whether shoppers can pay online at all. */
    default boolean on() {
        return true;
    }

    /** Makes a link to pay. */
    Made make(NewLink link) throws Trouble;

    /** What became of a link, with the payments made on it. */
    Asked ask(String link) throws Trouble;

    /** Cancels a link that nobody paid. False when it can no longer be cancelled: it was paid, or it ended. */
    boolean cancel(String link) throws Trouble;

    /**
     * Sends money of a payment back to where it came from. "reference" is the shop's own number of the refund: asked
     * again with it, the gateway sends nothing more and says how the first one stands.
     */
    Sent refund(String payment, BigDecimal amount, String reference) throws Trouble;

    /** How a refund the shop asked for stands, by the shop's own number of it; empty when the gateway has none. */
    Optional<Sent> askRefund(String payment, String reference) throws Trouble;

    /**
     * What the gateway did between two times, by its own clock: the payments that brought money, the refunds that did
     * not fail, and what it paid into the shop's bank. For the daily match.
     */
    Day day(Instant from, Instant to) throws Trouble;

    /**
     * A link to make: "reference" is the shop's own number of it, unique; "about" is what the gateway's page shows;
     * "back" is where the shopper comes back to.
     */
    record NewLink(String reference, String order, BigDecimal amount, String about, String name, String phone,
            Instant expires, URI back) {}

    /** A link the gateway made: its number there, and where the shopper pays. */
    record Made(String link, URI url) {}

    /** What became of a link. */
    enum State {
        /** It can still be paid. */
        OPEN,
        /** It was paid. */
        PAID,
        /** Its time is over, unpaid. */
        EXPIRED,
        /** It was cancelled, unpaid. */
        CANCELLED
    }

    /** A link as the gateway has it now. */
    record Asked(State state, List<Taken> payments) {}

    /**
     * A payment made on a link, with the gateway's number of it and how it was paid (upi, card, netbanking, wallet,
     * ...). Only a "captured" one brought money: one that failed or is still on its way did not.
     */
    record Taken(String payment, String method, BigDecimal amount, boolean captured, Instant at) {}

    /** How a refund stands. */
    enum Sending {
        /** On its way. */
        PENDING,
        /** The money went back. */
        SENT,
        /** It could not go: a person looks into it. */
        FAILED
    }

    /** A refund as the gateway has it: its number there, and how it stands. */
    record Sent(String refund, Sending sending) {}

    /** A refund the gateway made: its number there, the payment it sends money of, the amount, how it stands, and when. */
    record Gave(String refund, String payment, BigDecimal amount, Sending sending, Instant at) {}

    /** Money the gateway paid into the shop's bank: what came, and the fees with their tax that it kept back. */
    record Settled(String settlement, BigDecimal amount, BigDecimal fees, Instant at) {}

    /** What the gateway did between two times. */
    record Day(List<Taken> payments, List<Gave> refunds, List<Settled> settlements) {}

    /** Rupees with paise as the gateway counts them: in paise. */
    static long paise(BigDecimal rupees) {
        return rupees.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    /** Paise as rupees. */
    static BigDecimal rupees(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }

    /**
     * The gateway could not be reached, or said no. "status" is what it answered, or 0 when it did not answer. The
     * words never hold a key, nor what a shopper typed.
     */
    final class Trouble extends Exception {

        private final int status;

        Trouble(String message) {
            this(0, message);
        }

        Trouble(int status, String message) {
            super(message, null, false, false);
            this.status = status;
        }

        int status() {
            return status;
        }
    }

    /** No gateway: shoppers pay in cash at the door. */
    final class Off implements Gateway {

        private static Trouble off() {
            return new Trouble("Paying online is not set up.");
        }

        @Override
        public String name() {
            return "none";
        }

        @Override
        public boolean on() {
            return false;
        }

        @Override
        public Made make(NewLink link) throws Trouble {
            throw off();
        }

        @Override
        public Asked ask(String link) throws Trouble {
            throw off();
        }

        @Override
        public boolean cancel(String link) throws Trouble {
            throw off();
        }

        @Override
        public Sent refund(String payment, BigDecimal amount, String reference) throws Trouble {
            throw off();
        }

        @Override
        public Optional<Sent> askRefund(String payment, String reference) throws Trouble {
            throw off();
        }

        @Override
        public Day day(Instant from, Instant to) throws Trouble {
            throw off();
        }
    }
}
