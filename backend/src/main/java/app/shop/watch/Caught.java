package app.shop.watch;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.servlet.http.HttpServletRequest;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.UnsynchronizedAppenderBase;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.DisconnectedClientHelper;

/**
 * Every failure the server writes in its log, and every request that took too long, waits here in memory until the
 * watch keeps it in the database. Writing a line of the log must stay quick and never fail, so nothing here touches
 * the database; when too much comes at once, what does not fit is only counted.
 */
final class Caught extends UnsynchronizedAppenderBase<ILoggingEvent> {

    /** The name it has among the places the log goes to. */
    static final String NAME = "watch";

    /** The most that waits; more than this in the 15 seconds between two looks is only counted. */
    private static final int MOST = 500;

    private static final BlockingQueue<Noticed> waiting = new ArrayBlockingQueue<>(MOST);
    private static final AtomicLong left = new AtomicLong();

    private Caught() {}

    /**
     * Listens to the log of this server, once however often it is asked: again only when the log was set up anew
     * since, as the tests do.
     */
    static void listen() {
        if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
            return;
        }
        var root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        synchronized (Caught.class) {
            if (root.getAppender(NAME) != null) {
                return;
            }
            var caught = new Caught();
            caught.setName(NAME);
            caught.setContext(context);
            caught.start();
            root.addAppender(caught);
        }
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (!event.getLevel().isGreaterOrEqual(Level.ERROR) || event.getLoggerName().startsWith("app.shop.watch")) {
            return;
        }
        try {
            var thrown = event.getThrowableProxy() instanceof ThrowableProxy proxy ? proxy.getThrowable() : null;
            // a browser that went away before its answer came is no failure of ours
            if (thrown != null && DisconnectedClientHelper.isClientDisconnectedException(thrown)) {
                return;
            }
            add(Noticed.failure(event.getFormattedMessage(), thrown, event.getLoggerName(), route(),
                    event.getInstant()));
        } catch (RuntimeException e) {
            // a line of the log never fails because of the watch
            left.incrementAndGet();
        }
    }

    /** Adds something noticed, or only counts it when too much waits already. */
    static void add(Noticed noticed) {
        if (!waiting.offer(noticed)) {
            left.incrementAndGet();
        }
    }

    /** All that waits, taken out. */
    static List<Noticed> take() {
        var all = new ArrayList<Noticed>();
        waiting.drainTo(all);
        return all;
    }

    /** How many did not fit since the last time this was asked. */
    static long left() {
        return left.getAndSet(0);
    }

    /** The request this thread answers, such as "POST /api/shop/orders", if it answers one. */
    private static @Nullable String route() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? route(attributes.getRequest())
                : null;
    }

    /**
     * A request as its address is written in the code, such as "GET /api/shop/orders/{number}": never the address
     * itself, which can have an order number or a name in it.
     */
    static @Nullable String route(HttpServletRequest request) {
        var pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? null : request.getMethod() + " " + pattern;
    }
}
