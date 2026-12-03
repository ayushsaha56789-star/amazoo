package app.shop.storefront;

import java.time.Instant;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.alerts.Alerts;
import app.shop.customer.Sessions.Session;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Tell me when it is back": one text, once, to the number of the account, when a thing that is sold out can be bought
 * again. The text goes to a number that was confirmed with a code, so a guest signs in first. A thing is a variant: a
 * product in one colour and one size.
 */
@RestController
@RequestMapping("/api/shop/alerts")
class AlertController {

    /** The alerts of the account that wait, newest first. A guest has none. */
    record AlertsPage(List<AlertRow> rows) {}

    /**
     * An alert that waits for its thing: a product, by its web name, in one colour and size. "onSale" is false while
     * the shop does not sell it; the alert waits on, in case it comes back.
     */
    record AlertRow(long variant, String slug, String name, String colour, String size, boolean onSale,
            Instant asked) {}

    /** What the shopper agrees to before an alert waits, word for word. "waiting": it waits already. */
    record AlertOffer(long variant, String words, boolean waiting) {}

    /** "wanted": the alert is to wait, with the words of the offer that were shown, or to stop. */
    record AlertChange(@Nullable Boolean wanted, @Nullable String words) {}

    private final Alerts alerts;
    private final Shoppers shoppers;

    AlertController(Alerts alerts, Shoppers shoppers) {
        this.alerts = alerts;
        this.shoppers = shoppers;
    }

    @GetMapping
    AlertsPage alerts(HttpServletRequest request) {
        return page(shoppers.session(request).map(s -> alerts.waiting(s.customer())).orElse(List.of()));
    }

    @GetMapping("/{variant}")
    AlertOffer offer(@PathVariable long variant, HttpServletRequest request) {
        var session = signedIn(request);
        var words = alerts.offer(session.phone(), variant);
        boolean waiting = alerts.waiting(session.customer()).stream().anyMatch(a -> a.kind().id() == variant);
        return new AlertOffer(variant, words, waiting);
    }

    @PutMapping("/{variant}")
    AlertsPage change(@PathVariable long variant, @RequestBody AlertChange change, HttpServletRequest request) {
        var wanted = change.wanted();
        if (wanted == null) {
            throw new Refused("wanted", "A change says whether the alert is wanted.");
        }
        var session = signedIn(request);
        return page(wanted ? alerts.ask(session.customer(), session.phone(), variant, change.words())
                : alerts.stop(session.customer(), variant));
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request)
                .orElseThrow(() -> new Refused("phone", "Please sign in first, so that we know where to send the text."));
    }

    private static AlertsPage page(List<Alerts.Alert> waiting) {
        return new AlertsPage(waiting.stream().map(a -> new AlertRow(a.kind().id(), a.product().slug(),
                a.product().name(), a.kind().colour(), a.kind().size(), a.onSale(), a.asked())).toList());
    }
}
