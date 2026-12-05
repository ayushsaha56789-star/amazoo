package app.shop.payments;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every minute: asks the gateway about the payments that are not settled yet, and sends the money that is to go back.
 * On a thread of its own, since the gateway may take seconds to answer, and the shop's other work of the minute does
 * not wait for it; one sweep at a time.
 */
@Component
class PaymentSweep {

    /** How long one sweep starts new questions: the next minute's finds the rest. */
    private static final Duration AT_MOST = Duration.ofSeconds(20);

    private static final Logger log = LoggerFactory.getLogger(PaymentSweep.class);

    private final Payments payments;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("payments").daemon().factory());

    PaymentSweep(Payments payments) {
        this.payments = payments;
    }

    @Scheduled(cron = "${shop.payments.cron:0 * * * * *}")
    void sweep() {
        if (!busy.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.execute(() -> {
                try {
                    payments.sweep(Instant.now().plus(AT_MOST));
                } catch (RuntimeException e) {
                    log.error("Payments: the sweep stopped; the next one is in a minute", e);
                } finally {
                    busy.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            // the server stops
            busy.set(false);
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
