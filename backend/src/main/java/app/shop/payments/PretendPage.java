package app.shop.payments;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

import app.shop.platform.Rupees;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.HtmlUtils;

/**
 * The pay page of the pretend gateway, on this server: the order and its amount, a button that "pays" and one that
 * fails, as when a bank says no. No money moves. It is there only while the shop pretends; else nothing is.
 */
@Hidden
@Controller
class PretendPage {

    /** How the page looks: its only style, allowed by its hash and nothing else. */
    static final String STYLE = "body{font:16px/1.5 system-ui,sans-serif;max-width:30rem;margin:3rem auto;padding:0 1rem;"
            + "color:#1d1d1f}h1{font-size:1.4rem}.note{background:#fff4d6;border-radius:.5rem;padding:.6rem .8rem}"
            + "button{font:inherit;padding:.6rem 1rem;margin:.4rem .4rem 0 0;border-radius:.5rem;border:1px solid #888;"
            + "background:#fff;cursor:pointer}button[value=pay]{background:#1a7f37;border-color:#1a7f37;color:#fff}"
            + "a{color:#0b57d0}";

    /** The hash of the style, for the page's Content-Security-Policy. */
    static final String STYLE_HASH = "'sha256-" + Base64.getEncoder().encodeToString(sha256(STYLE)) + "'";

    private static final Pattern LINK = Pattern.compile("[A-Za-z0-9_]{1,64}");
    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, UTF_8);

    private final Gateway gateway;

    PretendPage(Gateway gateway) {
        this.gateway = gateway;
    }

    @GetMapping("/api/shop/payments/pretend/{id}")
    ResponseEntity<String> show(@PathVariable String id) {
        if (!(gateway instanceof Pretend pretend) || !LINK.matcher(id).matches()) {
            return ResponseEntity.notFound().build();
        }
        var found = pretend.link(id);
        if (found.isEmpty()) {
            return gone();
        }
        var link = found.get();
        var amount = Rupees.of(link.asked().amount());
        var body = new StringBuilder()
                .append("<h1>Pretend payment</h1>")
                .append("<p class=\"note\">No money moves: this page only pretends to be a payment gateway, on a laptop")
                .append(" or the test website.</p>")
                .append("<p>").append(escape(link.asked().about())).append(": <strong>").append(escape(amount))
                .append("</strong></p>");
        if (link.state() == Gateway.State.OPEN && !link.over()) {
            body.append("<form method=\"post\">")
                    .append("<button name=\"do\" value=\"pay\">Pay ").append(escape(amount)).append("</button>")
                    .append("<button name=\"do\" value=\"fail\">The bank says no</button>")
                    .append("</form>");
        } else if (link.state() == Gateway.State.PAID) {
            body.append("<p>This was paid.</p>").append(back(link));
        } else {
            body.append("<p>This link has ended: nothing can be paid on it.</p>").append(back(link));
        }
        return page(HttpStatus.OK, "Pretend payment", body.toString());
    }

    @PostMapping("/api/shop/payments/pretend/{id}")
    ResponseEntity<String> act(@PathVariable String id, @RequestParam(name = "do", defaultValue = "") String what) {
        if (!(gateway instanceof Pretend pretend) || !LINK.matcher(id).matches()) {
            return ResponseEntity.notFound().build();
        }
        var found = pretend.link(id);
        if (found.isEmpty()) {
            return gone();
        }
        var link = found.get();
        return switch (what) {
            case "pay" -> pretend.pay(id)
                    ? page(HttpStatus.OK, "Paid", "<h1>Paid</h1><p>The pretend gateway took the payment. No money"
                            + " moved.</p>" + back(link))
                    : page(HttpStatus.OK, "Not paid", "<h1>Not paid</h1><p>This link can no longer be paid.</p>"
                            + back(link));
            case "fail" -> pretend.fail(id)
                    ? page(HttpStatus.OK, "Not paid", "<h1>The bank said no</h1><p>Nothing was paid. The link can be"
                            + " paid again: <a href=\"\">try again</a>.</p>" + back(link))
                    : page(HttpStatus.OK, "Not paid", "<h1>Not paid</h1><p>This link can no longer be paid.</p>"
                            + back(link));
            default -> page(HttpStatus.BAD_REQUEST, "Not understood", "<h1>Not understood</h1><p>Pay, or say no.</p>");
        };
    }

    /** The way back to the shop, as a link: never sent on by itself. */
    private static String back(Pretend.Link link) {
        var back = link.asked().back();
        var scheme = back.getScheme() == null ? "" : back.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return "";
        }
        return "<p><a href=\"" + escape(back.toString()) + "\">Back to the shop</a></p>";
    }

    private static ResponseEntity<String> gone() {
        return page(HttpStatus.NOT_FOUND, "No such payment", "<h1>No such payment</h1><p>The pretend gateway forgets"
                + " its links when the server stops. Please go back to the shop and pay again.</p>");
    }

    private static ResponseEntity<String> page(HttpStatus status, String title, String body) {
        var html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<meta name=\"robots\" content=\"noindex\"><title>" + escape(title) + "</title>"
                + "<style>" + STYLE + "</style></head><body>" + body + "</body></html>";
        return ResponseEntity.status(status).contentType(HTML).body(html);
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text, UTF_8.name());
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
