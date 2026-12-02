package app.shop.staff;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.stereotype.Component;

/**
 * What the browser of a staff member holds: a session that says how far the person has come, and a token against other
 * websites. Both are new after every step, so whatever somebody saw before is worth nothing.
 */
@Component
class Tickets {

    /** Between the password and the code. */
    static final Duration HALF = Duration.ofMinutes(10);
    /** Then everybody signs in again, also when they kept working. Two hours without anything end a session earlier. */
    static final Duration WHOLE = Duration.ofHours(12);
    static final String TICKET = Tickets.class.getName();
    private static final String PHONE = TICKET + ".phone";

    private final Clock clock;
    private final CookieCsrfTokenRepository csrf = CookieCsrfTokenRepository.withHttpOnlyFalse();

    /** "whole" once both steps are done. Before, only the password (or a link) was right. */
    record Ticket(long id, UUID stamp, Instant since, boolean whole) {}

    Tickets(Clock clock) {
        this.clock = clock;
        // the pages read the token and send it back; other websites cannot read it, and the browser keeps it to itself
        csrf.setCookieCustomizer(c -> c.sameSite("Strict"));
    }

    CookieCsrfTokenRepository csrf() {
        return csrf;
    }

    Optional<Ticket> read(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null || !(session.getAttribute(TICKET) instanceof Ticket ticket)) {
            return Optional.empty();
        }
        var until = ticket.since().plus(ticket.whole() ? WHOLE : HALF);
        return clock.instant().isBefore(until) ? Optional.of(ticket) : Optional.empty();
    }

    void give(HttpServletRequest request, HttpServletResponse response, Ticket ticket) {
        end(request, response);
        request.getSession(true).setAttribute(TICKET, ticket);
    }

    void end(HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        csrf.saveToken(csrf.generateToken(request), request, response);
    }

    /** The secret of an app that is being set up. It only goes into the database once the app has shown a right code. */
    void phone(HttpServletRequest request, byte[] secret) {
        request.getSession(true).setAttribute(PHONE, secret);
    }

    Optional<byte[]> phone(HttpServletRequest request) {
        var session = request.getSession(false);
        return session != null && session.getAttribute(PHONE) instanceof byte[] secret ? Optional.of(secret) : Optional.empty();
    }

    Instant now() {
        return clock.instant();
    }

    static InsufficientAuthenticationException signInAgain() {
        return new InsufficientAuthenticationException("Please sign in again.");
    }
}
