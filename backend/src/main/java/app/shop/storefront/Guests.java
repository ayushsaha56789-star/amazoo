package app.shop.storefront;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * A shopper who has not signed in is known by a random number in a cookie of their browser, and by nothing else. The
 * number is made at their first change, and the cookie lasts a year from their last change.
 */
@Component
class Guests {

    private static final Duration KEPT = Duration.ofDays(365);

    private final String name;
    private final boolean secure;

    /** "secure": the cookie only goes over https. A laptop has none, so there the cookie has a plainer name. */
    Guests(@Value("${shop.guest.secure:true}") boolean secure) {
        this.secure = secure;
        this.name = secure ? "__Host-guest" : "guest";
    }

    Optional<UUID> known(HttpServletRequest request) {
        return Optional.ofNullable(request.getCookies()).stream().flatMap(Arrays::stream)
                .filter(c -> c.getName().equals(name)).map(Cookie::getValue).flatMap(v -> uuid(v).stream()).findFirst();
    }

    /** The guest who is asking, or a new one; either way the cookie is sent again. */
    UUID owner(HttpServletRequest request, HttpServletResponse response) {
        var owner = known(request).orElseGet(UUID::randomUUID);
        send(response, owner.toString(), KEPT);
        return owner;
    }

    /** The browser forgets its guest: after signing in, when what the guest had is in the account, and when signing out. */
    void forget(HttpServletResponse response) {
        send(response, "", Duration.ZERO);
    }

    private void send(HttpServletResponse response, String value, Duration kept) {
        var cookie = ResponseCookie.from(name, value).path("/").maxAge(kept).httpOnly(true).secure(secure)
                .sameSite("Lax").build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static Optional<UUID> uuid(String text) {
        try {
            return Optional.of(UUID.fromString(text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
