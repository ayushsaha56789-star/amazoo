package app.shop.storefront;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.cart.Carts;
import app.shop.customer.Customers;
import app.shop.customer.Networks;
import app.shop.customer.Phone;
import app.shop.customer.Sessions;
import app.shop.customer.Sessions.Session;
import app.shop.orders.Orders;
import app.shop.platform.Refused;
import app.shop.wishlist.Wishes;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who is shopping: a customer who signed in, known by a cookie of their browser, or else a guest. Signing in puts what
 * the guest had into the account, and the orders the number confirmed as a guest; signing out leaves the browser as a
 * new guest, with nothing.
 */
@Component("signedInOrGuest") // "shoppers" is the security filter chain of the shop
class Shoppers {

    /** The browser keeps the cookie as long as browsers allow; the server decides how long it works. */
    private static final Duration KEPT = Duration.ofDays(400);

    /**
     * How many new guests may come in an hour: from one network, from the networks around it, and from all. A guest is
     * a cart or a wishlist the shop keeps for a month, so nobody may make them without end.
     */
    static final int NEW_FROM_ONE_PLACE = 60;
    static final int NEW_FROM_AROUND = 300;
    static final int NEW_IN_ALL = 10_000;
    static final String MANY_NEW = "Many new carts were started from your network in the last hour. Please sign in"
            + " first, or try again later.";

    /** Signed in: the cookie gets "token". "kept" says how many things the guest had, which are in the account now. */
    record SignedIn(Phone phone, String token, int kept) {}

    private final Sessions sessions;
    private final Customers customers;
    private final Carts carts;
    private final Wishes wishes;
    private final Orders orders;
    private final Guests guests;
    private final PerNetwork newGuests;
    private final String name;
    private final boolean secure;

    /** "secure": the cookie only goes over https. A laptop has none, so there the cookie has a plainer name. */
    Shoppers(Sessions sessions, Customers customers, Carts carts, Wishes wishes, Orders orders, Guests guests,
            Networks networks, Clock clock, @Value("${shop.guest.secure:true}") boolean secure) {
        this.sessions = sessions;
        this.customers = customers;
        this.carts = carts;
        this.wishes = wishes;
        this.orders = orders;
        this.guests = guests;
        this.newGuests = new PerNetwork(networks, clock, NEW_FROM_ONE_PLACE, NEW_FROM_AROUND, NEW_IN_ALL);
        this.secure = secure;
        this.name = secure ? "__Host-shopper" : "shopper";
    }

    Optional<Session> session(HttpServletRequest request) {
        return token(request).flatMap(sessions::find);
    }

    /** Whose cart and wishlist the browser that asks has, if it has any yet. */
    Optional<UUID> known(HttpServletRequest request) {
        var session = session(request);
        return session.isPresent() ? session.map(Session::owner) : guests.known(request);
    }

    /**
     * Whose cart and wishlist a change is for: the customer's, or else the guest's, who may be new. A browser can make
     * up the number of a guest, so a guest is new until the shop keeps a cart or a wishlist for it.
     */
    UUID owner(HttpServletRequest request, HttpServletResponse response) {
        var session = session(request);
        if (session.isPresent()) {
            return session.get().owner();
        }
        var guest = guests.known(request);
        if ((guest.isEmpty() || !carts.has(guest.get()) && !wishes.has(guest.get()))
                && newGuests.tooMany(request.getRemoteAddr())) {
            throw new Refused("guest", MANY_NEW);
        }
        return guests.owner(request, response);
    }

    /**
     * Signs the browser that asks in, for a phone whose code was right. What its guest had joins the account; a
     * session it had before ends.
     */
    @Transactional
    SignedIn signIn(Phone phone, HttpServletRequest request) {
        token(request).ifPresent(sessions::end);
        var customer = customers.signIn(phone);
        var guest = guests.known(request);
        int kept = 0;
        if (guest.isPresent()) {
            // the wishlist first, then the cart: the order in which a move between them takes them too
            kept = wishes.join(guest.get(), customer.owner());
            kept += carts.join(guest.get(), customer.owner());
        }
        // what the number ordered as a guest, from any browser, is in the account from now on
        orders.join(phone.number(), customer.id());
        return new SignedIn(phone, sessions.start(customer.id()), kept);
    }

    /** Signs the browser that asks out, and with "everywhere" every other browser of the account too. */
    void signOut(HttpServletRequest request, boolean everywhere) {
        var token = token(request);
        if (everywhere) {
            token.flatMap(sessions::find).ifPresent(s -> sessions.endAll(s.customer()));
        }
        token.ifPresent(sessions::end);
    }

    void remember(HttpServletResponse response, String token) {
        send(response, token, KEPT);
    }

    void forget(HttpServletResponse response) {
        send(response, "", Duration.ZERO);
    }

    private Optional<String> token(HttpServletRequest request) {
        return Optional.ofNullable(request.getCookies()).stream().flatMap(Arrays::stream)
                .filter(c -> c.getName().equals(name)).map(Cookie::getValue).filter(v -> !v.isEmpty()).findFirst();
    }

    private void send(HttpServletResponse response, String value, Duration kept) {
        var cookie = ResponseCookie.from(name, value).path("/").maxAge(kept).httpOnly(true).secure(secure)
                .sameSite("Lax").build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }
}
