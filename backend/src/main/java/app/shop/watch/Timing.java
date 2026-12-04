package app.shop.watch;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Times every answer of the server, and notices those that took longer than they may (3 seconds): a shopper who waits
 * that long often leaves. Not the photos and films, nor what people send in, such as a film for a product: those
 * take as long as the line of the person is slow.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class Timing extends OncePerRequestFilter {

    private final Duration limit;

    Timing(@Value("${shop.watch.slow:PT3S}") Duration limit) {
        this.limit = limit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var path = request.getRequestURI();
        var type = request.getContentType();
        return path.startsWith("/media/") || path.startsWith("/actuator/")
                || type != null && type.toLowerCase(Locale.ROOT).startsWith("multipart/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            var took = Duration.ofNanos(System.nanoTime() - start);
            if (took.compareTo(limit) > 0 && !request.isAsyncStarted()) {
                var route = Caught.route(request);
                if (route != null) {
                    Caught.add(Noticed.slow(route, took, limit, Instant.now()));
                }
            }
        }
    }
}
