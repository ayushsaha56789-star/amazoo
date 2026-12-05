package app.shop.payments;

import java.util.regex.Pattern;

import io.swagger.v3.oas.annotations.Hidden;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What Razorpay tells the shop by itself, its webhook: that a link was paid or ended, or how a refund went. Believed
 * only when signed with the webhook's secret, and even then it only makes the shop ask Razorpay at once: what Razorpay
 * answers decides. The same message again is taken once. Nothing of what came is written down in the log.
 */
@Hidden
@RestController
class RazorpayHooks {

    /** A number Razorpay gives: plink_..., rfnd_..., and those of its messages. */
    private static final Pattern NUMBER = Pattern.compile("[A-Za-z0-9_]{1,64}");

    private final Gateway gateway;
    private final PaymentSetup setup;
    private final Payments payments;
    private final JsonMapper json;

    RazorpayHooks(Gateway gateway, PaymentSetup setup, Payments payments, JsonMapper json) {
        this.gateway = gateway;
        this.setup = setup;
        this.payments = payments;
        this.json = json;
    }

    @PostMapping("/api/shop/payments/razorpay")
    ResponseEntity<Void> heard(@RequestBody(required = false) byte @Nullable [] body,
            @RequestHeader(name = "X-Razorpay-Signature", required = false) @Nullable String signature,
            @RequestHeader(name = "X-Razorpay-Event-Id", required = false) @Nullable String event) {
        var secret = setup.webhookSecret().strip();
        if (!(gateway instanceof Razorpay) || secret.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (body == null || signature == null || !Razorpay.signed(body, signature, secret)) {
            return ResponseEntity.badRequest().build();
        }
        @Nullable JsonNode said;
        try {
            said = json.readTree(body);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().build();
        }
        if (said == null || !said.isObject()) {
            return ResponseEntity.badRequest().build();
        }
        var kind = text(said.path("event"));
        var once = event != null && NUMBER.matcher(event).matches() ? event : null;
        var payload = said.path("payload");
        if (kind.startsWith("payment_link.")) {
            var link = text(payload.path("payment_link").path("entity").path("id"));
            if (NUMBER.matcher(link).matches()) {
                payments.heard(once, kind, link);
            }
        } else if (kind.equals("refund.processed") || kind.equals("refund.failed")) {
            var refund = text(payload.path("refund").path("entity").path("id"));
            if (NUMBER.matcher(refund).matches()) {
                payments.heard(once, kind, refund,
                        kind.equals("refund.processed") ? Gateway.Sending.SENT : Gateway.Sending.FAILED);
            }
        }
        // anything else it tells is not needed here, and answered all the same: else Razorpay would send it again
        return ResponseEntity.ok().build();
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }
}
