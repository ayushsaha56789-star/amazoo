package app.shop.payments;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Razorpay, through its web API: a payment link for each try to pay an order, paid on Razorpay's own page, and refunds
 * to where the money came from. Razorpay sends no text nor email about a link: the shopper goes to it from the checkout.
 * The keys go in a header and never in the log, and neither does what Razorpay says about a shopper. Only https carries
 * the keys, but to a Razorpay on this very computer, as in the tests.
 */
final class Razorpay implements Gateway {

    /** How long Razorpay may take to answer. */
    static final Duration ANSWER_WITHIN = Duration.ofSeconds(20);

    /** How many Razorpay gives on one page of a list: at most 100. */
    private static final int PAGE = 100;

    /** At most this many of a kind on a day: with more, the match says so rather than count a part. */
    private static final int MOST = 100_000;

    /** A number Razorpay gives: plink_..., pay_..., rfnd_..., setl_... */
    private static final Pattern NUMBER = Pattern.compile("[A-Za-z0-9_]{1,64}");
    private static final Pattern THIS_COMPUTER = Pattern.compile("https?://(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d+)?",
            Pattern.CASE_INSENSITIVE);

    private final HttpClient http;
    private final URI api;
    private final String auth;
    private final JsonMapper json;

    Razorpay(PaymentSetup setup, JsonMapper json) {
        var address = setup.api().strip().replaceAll("/+$", "");
        if (!address.toLowerCase(Locale.ROOT).startsWith("https://") && !THIS_COMPUTER.matcher(address).matches()) {
            throw new IllegalArgumentException("Razorpay's web API is only ever reached over https.");
        }
        this.api = URI.create(address + "/");
        this.auth = "Basic " + Base64.getEncoder()
                .encodeToString((setup.keyId().strip() + ":" + setup.keySecret().strip()).getBytes(UTF_8));
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public String name() {
        return "razorpay";
    }

    @Override
    public Made make(NewLink link) throws Trouble {
        var body = new LinkedHashMap<String, Object>();
        body.put("amount", Gateway.paise(link.amount()));
        body.put("currency", "INR");
        body.put("accept_partial", false);
        body.put("reference_id", link.reference());
        body.put("description", link.about());
        body.put("customer", Map.of("name", link.name(), "contact", link.phone()));
        body.put("notify", Map.of("sms", false, "email", false));
        body.put("reminder_enable", false);
        body.put("expire_by", link.expires().getEpochSecond());
        body.put("callback_url", link.back().toString());
        body.put("callback_method", "get");
        body.put("notes", Map.of("order", link.order()));
        var answer = send("POST", "v1/payment_links", body, null);
        var id = text(answer, "id");
        var url = text(answer, "short_url");
        if (id == null || !NUMBER.matcher(id).matches() || url == null || !url.startsWith("https://")) {
            throw new Trouble("Razorpay made the link, but did not say where it is.");
        }
        return new Made(id, URI.create(url));
    }

    @Override
    public Asked ask(String link) throws Trouble {
        var answer = send("GET", "v1/payment_links/" + number(link), null, null);
        var state = switch (String.valueOf(text(answer, "status"))) {
            case "paid" -> State.PAID;
            case "expired" -> State.EXPIRED;
            case "cancelled" -> State.CANCELLED;
            default -> State.OPEN;
        };
        var taken = new ArrayList<Taken>();
        for (var payment : answer.path("payments")) {
            var id = text(payment, "payment_id");
            if (id == null || !NUMBER.matcher(id).matches()) {
                continue;
            }
            var method = text(payment, "method");
            var at = payment.path("created_at").asLong(0);
            // money that came, also when it went back since: a payment sent back whole says "refunded"
            var status = text(payment, "status");
            var came = "captured".equals(status) || "refunded".equals(status);
            taken.add(new Taken(id, method == null || method.isBlank() ? "online" : method,
                    Gateway.rupees(payment.path("amount").asLong(0)), came,
                    at > 0 ? Instant.ofEpochSecond(at) : Instant.now()));
        }
        return new Asked(state, taken);
    }

    @Override
    public boolean cancel(String link) throws Trouble {
        try {
            send("POST", "v1/payment_links/" + number(link) + "/cancel", null, null);
            return true;
        } catch (Trouble e) {
            if (e.status() == 400) {
                // paid, ended or cancelled already
                return false;
            }
            throw e;
        }
    }

    @Override
    public Sent refund(String payment, BigDecimal amount, String reference) throws Trouble {
        var body = new LinkedHashMap<String, Object>();
        body.put("amount", Gateway.paise(amount));
        body.put("speed", "normal");
        body.put("receipt", reference);
        body.put("notes", Map.of("reference", reference));
        return sent(send("POST", "v1/payments/" + number(payment) + "/refund", body, reference));
    }

    @Override
    public Optional<Sent> askRefund(String payment, String reference) throws Trouble {
        var answer = send("GET", "v1/payments/" + number(payment) + "/refunds?count=100", null, null);
        for (var refund : answer.path("items")) {
            if (reference.equals(text(refund, "receipt"))) {
                return Optional.of(sent(refund));
            }
        }
        return Optional.empty();
    }

    @Override
    public Day day(Instant from, Instant to) throws Trouble {
        var payments = new ArrayList<Taken>();
        for (var payment : all("v1/payments", from, to)) {
            var id = text(payment, "id");
            var at = at(payment);
            // only money that came: not a payment that failed, nor one still on its way; one sent back later did come
            if (id == null || !NUMBER.matcher(id).matches() || at == null || !payment.path("captured").asBoolean(false)) {
                continue;
            }
            var method = text(payment, "method");
            payments.add(new Taken(id, method == null || method.isBlank() ? "online" : method,
                    Gateway.rupees(payment.path("amount").asLong(0)), true, at));
        }
        var refunds = new ArrayList<Gave>();
        for (var refund : all("v1/refunds", from, to)) {
            var id = text(refund, "id");
            var payment = text(refund, "payment_id");
            var at = at(refund);
            // one without its own number is not one: the match goes on with the others
            if (id == null || !NUMBER.matcher(id).matches() || payment == null || !NUMBER.matcher(payment).matches()
                    || at == null) {
                continue;
            }
            var sent = sent(refund);
            if (sent.sending() != Sending.FAILED) {
                refunds.add(new Gave(sent.refund(), payment, Gateway.rupees(refund.path("amount").asLong(0)),
                        sent.sending(), at));
            }
        }
        var settlements = new ArrayList<Settled>();
        for (var settlement : all("v1/settlements", from, to)) {
            var id = text(settlement, "id");
            var at = at(settlement);
            // only money that reached the bank
            if (id == null || !NUMBER.matcher(id).matches() || at == null
                    || !"processed".equals(text(settlement, "status"))) {
                continue;
            }
            settlements.add(new Settled(id, Gateway.rupees(settlement.path("amount").asLong(0)),
                    Gateway.rupees(settlement.path("fees").asLong(0)), at));
        }
        return new Day(payments, refunds, settlements);
    }

    /** Everything of a list Razorpay made between two times, page after page. */
    private List<JsonNode> all(String list, Instant from, Instant to) throws Trouble {
        var items = new ArrayList<JsonNode>();
        for (int skip = 0;; skip += PAGE) {
            var answer = send("GET", list + "?from=" + from.getEpochSecond() + "&to=" + to.getEpochSecond() + "&count="
                    + PAGE + "&skip=" + skip, null, null);
            int found = 0;
            for (var item : answer.path("items")) {
                items.add(item);
                found++;
            }
            if (found < PAGE) {
                return items;
            }
            if (items.size() >= MOST) {
                throw new Trouble("Razorpay has more than " + MOST + " of them: too many to match.");
            }
        }
    }

    /** When Razorpay made something, by its own clock. */
    private static @Nullable Instant at(JsonNode node) {
        long at = node.path("created_at").asLong(0);
        return at > 0 ? Instant.ofEpochSecond(at) : null;
    }

    /** Whether Razorpay signed what it sent: the HMAC-SHA256 of the body with the webhook's secret, in hex. */
    static boolean signed(byte[] body, String signature, String secret) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(UTF_8), "HmacSHA256"));
            var expected = HexFormat.of().formatHex(mac.doFinal(body)).getBytes(UTF_8);
            return MessageDigest.isEqual(expected, signature.strip().toLowerCase(Locale.ROOT).getBytes(UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    private Sent sent(JsonNode refund) throws Trouble {
        var id = text(refund, "id");
        if (id == null || !NUMBER.matcher(id).matches()) {
            throw new Trouble("Razorpay took the refund, but did not say its number.");
        }
        var sending = switch (String.valueOf(text(refund, "status"))) {
            case "processed" -> Sending.SENT;
            case "failed" -> Sending.FAILED;
            default -> Sending.PENDING;
        };
        return new Sent(id, sending);
    }

    private JsonNode send(String method, String path, @Nullable Object body, @Nullable String idempotency)
            throws Trouble {
        var request = HttpRequest.newBuilder(api.resolve(path))
                .timeout(ANSWER_WITHIN)
                .header("Authorization", auth)
                .header("Accept", "application/json");
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), UTF_8));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (idempotency != null) {
            request.header("X-Refund-Idempotency", idempotency);
        }
        HttpResponse<String> answer;
        try {
            answer = http.send(request.build(), HttpResponse.BodyHandlers.ofString(UTF_8));
        } catch (HttpConnectTimeoutException e) {
            throw new Trouble("Razorpay could not be reached.");
        } catch (HttpTimeoutException e) {
            throw new Trouble("Razorpay did not answer in time.");
        } catch (IOException e) {
            throw new Trouble("Razorpay could not be reached.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Trouble("The server stopped while it asked Razorpay.");
        }
        int status = answer.statusCode();
        if (status == 401) {
            throw new Trouble(status, "Razorpay did not take the keys: SHOP_RAZORPAY_KEY_ID and"
                    + " SHOP_RAZORPAY_KEY_SECRET may not be right, or be the keys of the other mode (test or live).");
        }
        if (status < 200 || status > 299) {
            throw new Trouble(status, "Razorpay said no (" + status + ")" + said(answer.body()));
        }
        try {
            return json.readTree(answer.body());
        } catch (JacksonException e) {
            throw new Trouble(status, "Razorpay answered in a way the shop cannot read.");
        }
    }

    /** What Razorpay said was wrong, in its words, kept short: never what the shopper typed, which it does not repeat. */
    private String said(String body) {
        try {
            var words = text(json.readTree(body).path("error"), "description");
            if (words == null || words.isBlank()) {
                return ".";
            }
            words = words.replaceAll("\\s+", " ").strip();
            return ": " + (words.length() > 200 ? words.substring(0, 200) + "..." : words);
        } catch (JacksonException e) {
            return ".";
        }
    }

    private static String number(String id) throws Trouble {
        if (!NUMBER.matcher(id).matches()) {
            throw new Trouble("Not a number Razorpay gives.");
        }
        return id;
    }

    private static @Nullable String text(JsonNode node, String name) {
        var value = node.path(name);
        return value.isString() || value.isNumber() ? value.asString() : null;
    }
}
