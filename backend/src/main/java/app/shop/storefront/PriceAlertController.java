package app.shop.storefront;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.alerts.PriceAlerts;
import app.shop.customer.Sessions.Session;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Tell me when the price comes down": one text, once, to the number of the account, when a thing costs no more than
 * the shopper said, without delivery, and can be bought. The text goes to a number that was confirmed with a code, so a
 * guest signs in first. A thing is a variant: a product in one colour and one size.
 */
@RestController
@RequestMapping("/api/shop/price-alerts")
class PriceAlertController {

    /** The price alerts of the account that wait, newest first. A guest has none. */
    record PriceAlertsPage(List<PriceAlertRow> rows) {}

    /**
     * A price alert that waits for its thing: a product, by its web name, in one colour and size. "atMost" is the price
     * asked for and "now" the price now, if it has one, both in rupees without delivery, such as "599.00". "onSale" is
     * false while the shop does not sell it; the alert waits on, in case it comes back.
     */
    record PriceAlertRow(long variant, String slug, String name, String colour, String size, String atMost,
            @Nullable String now, boolean onSale, Instant asked) {}

    /** What the shopper agrees to before a price alert waits for "atMost", word for word. */
    record PriceAlertOffer(long variant, String atMost, String words) {}

    /** "wanted": the alert is to wait for "atMost", with the words of the offer that were shown, or to stop. */
    record PriceAlertChange(@Nullable Boolean wanted, @Nullable BigDecimal atMost, @Nullable String words) {}

    private final PriceAlerts alerts;
    private final Shoppers shoppers;

    PriceAlertController(PriceAlerts alerts, Shoppers shoppers) {
        this.alerts = alerts;
        this.shoppers = shoppers;
    }

    @GetMapping
    PriceAlertsPage alerts(HttpServletRequest request) {
        return page(shoppers.session(request).map(s -> alerts.waiting(s.customer())).orElse(List.of()));
    }

    /** The words for a price in whole rupees, less than the price now, such as /api/shop/price-alerts/12?atMost=499. */
    @GetMapping("/{variant}")
    PriceAlertOffer offer(@PathVariable long variant, @RequestParam(required = false) @Nullable BigDecimal atMost,
            HttpServletRequest request) {
        var session = signedIn(request);
        var words = alerts.offer(session.phone(), variant, atMost);
        // the offer turned away a price that is missing or not in whole rupees
        return new PriceAlertOffer(variant, text(Objects.requireNonNull(atMost)), words);
    }

    @PutMapping("/{variant}")
    PriceAlertsPage change(@PathVariable long variant, @RequestBody PriceAlertChange change,
            HttpServletRequest request) {
        var wanted = change.wanted();
        if (wanted == null) {
            throw new Refused("wanted", "A change says whether the alert is wanted.");
        }
        var session = signedIn(request);
        return page(wanted ? alerts.ask(session.customer(), session.phone(), variant, change.atMost(), change.words())
                : alerts.stop(session.customer(), variant));
    }

    private Session signedIn(HttpServletRequest request) {
        return shoppers.session(request).orElseThrow(
                () -> new Refused("phone", "Please sign in first, so that we know where to send the text."));
    }

    private static PriceAlertsPage page(List<PriceAlerts.PriceAlert> waiting) {
        return new PriceAlertsPage(waiting.stream().map(a -> new PriceAlertRow(a.kind().id(), a.product().slug(),
                a.product().name(), a.kind().colour(), a.kind().size(), text(a.atMost()),
                a.now() == null ? null : text(a.now()), a.onSale(), a.asked())).toList());
    }

    private static String text(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
