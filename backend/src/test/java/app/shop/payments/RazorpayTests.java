package app.shop.payments;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shop and Razorpay: what the shop asks, as Razorpay's web API wants it, and what it makes of the answers; and
 * what Razorpay tells the shop by itself, believed only when signed. A Razorpay of its own on this computer answers,
 * with made-up numbers; no key here is real.
 */
class RazorpayTests {

    private static final String KEY = "rzp_test_EXAMPLE000001";
    private static final String SECRET = "not-a-real-secret";
    private static final String HOOK_SECRET = "not-a-real-webhook-secret";

    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<Came> came = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private Razorpay razorpay;

    /** What the Razorpay of this test answers to a request. */
    private record Answer(int status, String body) {}

    /** A request that came to it. */
    private record Came(String request, Headers headers, String body) {}

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            var uri = exchange.getRequestURI();
            var request = exchange.getRequestMethod() + " " + uri.getRawPath()
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            came.add(new Came(request, exchange.getRequestHeaders(),
                    new String(exchange.getRequestBody().readAllBytes(), UTF_8)));
            var answer = answers.getOrDefault(request,
                    new Answer(404, "{\"error\":{\"description\":\"The requested URL was not found on the server.\"}}"));
            var bytes = answer.body().getBytes(UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        razorpay = new Razorpay(new PaymentSetup(KEY, SECRET, "", "http://127.0.0.1:" + server.getAddress().getPort()),
                json);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void aLinkToPayAndWhatWasPaidOnIt() throws Exception {
        answers.put("POST /v1/payment_links", new Answer(200,
                "{\"id\":\"plink_EXAMPLE0001\",\"short_url\":\"https://rzp.io/i/example\",\"status\":\"created\"}"));
        var expires = Instant.parse("2026-12-05T10:20:00Z");
        var made = razorpay.make(new Gateway.NewLink("123456789-1-ABCDEF", "123-456-789", new BigDecimal("547.00"),
                "Order 123-456-789", "Asha Rao", "+919800000001", expires,
                URI.create("https://shop.example/pay/123-456-789")));
        assertThat(made.link()).isEqualTo("plink_EXAMPLE0001");
        assertThat(made.url()).hasToString("https://rzp.io/i/example");

        var request = came.getLast();
        assertThat(request.headers().getFirst("Authorization"))
                .isEqualTo("Basic " + Base64.getEncoder().encodeToString((KEY + ":" + SECRET).getBytes(UTF_8)));
        var body = json.readTree(request.body());
        // in paise, once, and for this order alone
        assertThat(body.get("amount").asLong()).isEqualTo(54700);
        assertThat(body.get("currency").asString()).isEqualTo("INR");
        assertThat(body.get("accept_partial").asBoolean()).isFalse();
        assertThat(body.get("reference_id").asString()).isEqualTo("123456789-1-ABCDEF");
        assertThat(body.get("expire_by").asLong()).isEqualTo(expires.getEpochSecond());
        assertThat(body.get("callback_url").asString()).isEqualTo("https://shop.example/pay/123-456-789");
        assertThat(body.get("callback_method").asString()).isEqualTo("get");
        // the shop sends its own texts: Razorpay sends none
        assertThat(body.get("notify").get("sms").asBoolean()).isFalse();
        assertThat(body.get("notify").get("email").asBoolean()).isFalse();

        answers.put("GET /v1/payment_links/plink_EXAMPLE0001", new Answer(200, """
                {"id":"plink_EXAMPLE0001","status":"paid","payments":[
                  {"payment_id":"pay_EXAMPLE0001","method":"upi","amount":54700,"status":"captured","created_at":1764930000},
                  {"payment_id":"pay_EXAMPLE0002","method":"card","amount":54700,"status":"failed","created_at":1764929000},
                  {"payment_id":"../../v1/x","method":"upi","amount":54700,"status":"captured","created_at":1764930000}
                ]}"""));
        var asked = razorpay.ask("plink_EXAMPLE0001");
        assertThat(asked.state()).isEqualTo(Gateway.State.PAID);
        // a number that is not one of Razorpay's is left out
        assertThat(asked.payments()).hasSize(2);
        var paid = asked.payments().getFirst();
        assertThat(paid.payment()).isEqualTo("pay_EXAMPLE0001");
        assertThat(paid.method()).isEqualTo("upi");
        assertThat(paid.amount()).isEqualByComparingTo("547.00");
        assertThat(paid.captured()).isTrue();
        assertThat(paid.at()).isEqualTo(Instant.ofEpochSecond(1764930000));
        assertThat(asked.payments().get(1).captured()).isFalse();

        answers.put("GET /v1/payment_links/plink_EXAMPLE0002", new Answer(200,
                "{\"id\":\"plink_EXAMPLE0002\",\"status\":\"expired\",\"payments\":null}"));
        assertThat(razorpay.ask("plink_EXAMPLE0002").state()).isEqualTo(Gateway.State.EXPIRED);
        assertThat(razorpay.ask("plink_EXAMPLE0002").payments()).isEmpty();
    }

    @Test
    void aLinkIsCancelledOnlyWhileItIsOpen() throws Exception {
        answers.put("POST /v1/payment_links/plink_EXAMPLE0001/cancel", new Answer(200, "{\"status\":\"cancelled\"}"));
        assertThat(razorpay.cancel("plink_EXAMPLE0001")).isTrue();
        // paid, ended or cancelled before
        answers.put("POST /v1/payment_links/plink_EXAMPLE0002/cancel", new Answer(400,
                "{\"error\":{\"description\":\"Payment link cannot be cancelled as it is already paid\"}}"));
        assertThat(razorpay.cancel("plink_EXAMPLE0002")).isFalse();
        answers.put("POST /v1/payment_links/plink_EXAMPLE0003/cancel", new Answer(502, "{}"));
        assertThatThrownBy(() -> razorpay.cancel("plink_EXAMPLE0003")).isInstanceOf(Gateway.Trouble.class)
                .satisfies(e -> assertThat(((Gateway.Trouble) e).status()).isEqualTo(502));
        // never a path of its own
        assertThatThrownBy(() -> razorpay.cancel("../orders")).isInstanceOf(Gateway.Trouble.class);
    }

    @Test
    void moneyGoesBackOnceAndIsFoundAgainByTheShopsNumber() throws Exception {
        answers.put("POST /v1/payments/pay_EXAMPLE0001/refund", new Answer(200,
                "{\"id\":\"rfnd_EXAMPLE0001\",\"amount\":10050,\"receipt\":\"RABCDEFGHJKLMNPQ\",\"status\":\"pending\"}"));
        var sent = razorpay.refund("pay_EXAMPLE0001", new BigDecimal("100.50"), "RABCDEFGHJKLMNPQ");
        assertThat(sent).isEqualTo(new Gateway.Sent("rfnd_EXAMPLE0001", Gateway.Sending.PENDING));
        var request = came.getLast();
        // Razorpay makes no second refund for the same number
        assertThat(request.headers().getFirst("X-Refund-Idempotency")).isEqualTo("RABCDEFGHJKLMNPQ");
        var body = json.readTree(request.body());
        assertThat(body.get("amount").asLong()).isEqualTo(10050);
        assertThat(body.get("receipt").asString()).isEqualTo("RABCDEFGHJKLMNPQ");

        answers.put("GET /v1/payments/pay_EXAMPLE0001/refunds?count=100", new Answer(200, """
                {"count":2,"items":[
                  {"id":"rfnd_EXAMPLE0002","receipt":"ROTHER0000000001","status":"failed"},
                  {"id":"rfnd_EXAMPLE0001","receipt":"RABCDEFGHJKLMNPQ","status":"processed"}
                ]}"""));
        assertThat(razorpay.askRefund("pay_EXAMPLE0001", "RABCDEFGHJKLMNPQ"))
                .contains(new Gateway.Sent("rfnd_EXAMPLE0001", Gateway.Sending.SENT));
        assertThat(razorpay.askRefund("pay_EXAMPLE0001", "ROTHER0000000001"))
                .contains(new Gateway.Sent("rfnd_EXAMPLE0002", Gateway.Sending.FAILED));
        assertThat(razorpay.askRefund("pay_EXAMPLE0001", "RNEVERSENT000001")).isEmpty();
    }

    @Test
    void wrongKeysAndAnythingButHttpsAreTold() throws IOException {
        answers.put("GET /v1/payment_links/plink_EXAMPLE0001", new Answer(401,
                "{\"error\":{\"description\":\"Authentication failed\"}}"));
        assertThatThrownBy(() -> razorpay.ask("plink_EXAMPLE0001")).isInstanceOf(Gateway.Trouble.class)
                .hasMessageContaining("SHOP_RAZORPAY_KEY_ID")
                .satisfies(e -> assertThat(((Gateway.Trouble) e).status()).isEqualTo(401));
        assertThatThrownBy(() -> new Razorpay(new PaymentSetup(KEY, SECRET, "", "http://api.razorpay.com"), json))
                .isInstanceOf(IllegalArgumentException.class);
        int free;
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            free = socket.getLocalPort();
        }
        var nowhere = new Razorpay(new PaymentSetup(KEY, SECRET, "", "http://127.0.0.1:" + free), json);
        assertThatThrownBy(() -> nowhere.ask("plink_EXAMPLE0001")).isInstanceOf(Gateway.Trouble.class)
                .satisfies(e -> assertThat(((Gateway.Trouble) e).status()).isZero());
    }

    @Test
    void aPaymentSentBackSinceDidComeOnTheLink() throws Exception {
        answers.put("GET /v1/payment_links/plink_EXAMPLE0003", new Answer(200, """
                {"id":"plink_EXAMPLE0003","status":"paid","payments":[
                  {"payment_id":"pay_EXAMPLE0003","method":"upi","amount":54700,"status":"refunded","created_at":1764930000}
                ]}"""));
        var asked = razorpay.ask("plink_EXAMPLE0003");
        assertThat(asked.state()).isEqualTo(Gateway.State.PAID);
        assertThat(asked.payments()).singleElement().satisfies(paid -> {
            assertThat(paid.payment()).isEqualTo("pay_EXAMPLE0003");
            assertThat(paid.captured()).isTrue();
        });
    }

    @Test
    void theDaysListsAreReadPageAfterPage() throws Exception {
        var from = Instant.parse("2026-12-03T17:30:00Z");
        var to = Instant.parse("2026-12-04T19:30:00Z");
        var times = "?from=" + from.getEpochSecond() + "&to=" + to.getEpochSecond() + "&count=100&skip=";
        long at = from.getEpochSecond() + 3600;
        var full = new StringBuilder("{\"count\":100,\"items\":[");
        for (int i = 0; i < 100; i++) {
            full.append(i == 0 ? "" : ",")
                    .append("{\"id\":\"pay_EXAMPLE%04d\",\"method\":\"upi\",\"amount\":10000,\"status\":\"captured\","
                            .formatted(i))
                    .append("\"captured\":true,\"created_at\":").append(at + i).append('}');
        }
        answers.put("GET /v1/payments" + times + "0", new Answer(200, full.append("]}").toString()));
        // a page of fewer than 100 is the last
        answers.put("GET /v1/payments" + times + "100", new Answer(200, """
                {"count":6,"items":[
                  {"id":"pay_EXAMPLE0100","method":"card","amount":54700,"status":"refunded","captured":true,"created_at":%1$d},
                  {"id":"pay_EXAMPLE0101","method":"card","amount":54700,"status":"failed","captured":false,"created_at":%1$d},
                  {"id":"pay_EXAMPLE0102","method":"upi","amount":54700,"status":"authorized","captured":false,"created_at":%1$d},
                  {"id":"../../v1/x","method":"upi","amount":54700,"status":"captured","captured":true,"created_at":%1$d},
                  {"id":"pay_EXAMPLE0103","amount":20000,"status":"captured","captured":true,"created_at":%1$d},
                  {"id":"pay_EXAMPLE0104","method":"upi","amount":20000,"status":"captured","captured":true}
                ]}""".formatted(at)));
        answers.put("GET /v1/refunds" + times + "0", new Answer(200, """
                {"count":5,"items":[
                  {"id":"rfnd_EXAMPLE0001","payment_id":"pay_EXAMPLE0100","amount":54700,"status":"processed","created_at":%1$d},
                  {"id":"rfnd_EXAMPLE0002","payment_id":"pay_EXAMPLE0007","amount":2500,"status":"pending","created_at":%1$d},
                  {"id":"rfnd_EXAMPLE0003","payment_id":"pay_EXAMPLE0008","amount":2500,"status":"failed","created_at":%1$d},
                  {"payment_id":"pay_EXAMPLE0009","amount":2500,"status":"processed","created_at":%1$d},
                  {"id":"rfnd_EXAMPLE0005","payment_id":"../x","amount":2500,"status":"processed","created_at":%1$d}
                ]}""".formatted(at)));
        answers.put("GET /v1/settlements" + times + "0", new Answer(200, """
                {"count":2,"items":[
                  {"id":"setl_EXAMPLE0001","amount":980000,"fees":20000,"status":"processed","created_at":%1$d},
                  {"id":"setl_EXAMPLE0002","amount":50000,"fees":1000,"status":"created","created_at":%1$d}
                ]}""".formatted(at)));

        var day = razorpay.day(from, to);
        // only money that came, also when it went back since
        assertThat(day.payments()).hasSize(102);
        assertThat(day.payments().getFirst()).isEqualTo(new Gateway.Taken("pay_EXAMPLE0000", "upi",
                new BigDecimal("100.00"), true, Instant.ofEpochSecond(at)));
        assertThat(day.payments()).extracting(Gateway.Taken::payment)
                .contains("pay_EXAMPLE0099", "pay_EXAMPLE0100", "pay_EXAMPLE0103")
                .doesNotContain("pay_EXAMPLE0101", "pay_EXAMPLE0102", "pay_EXAMPLE0104", "../../v1/x");
        assertThat(day.payments().get(100)).isEqualTo(new Gateway.Taken("pay_EXAMPLE0100", "card",
                new BigDecimal("547.00"), true, Instant.ofEpochSecond(at)));
        assertThat(day.payments().getLast().method()).isEqualTo("online");
        // a refund that failed gave nothing back, and one without its numbers is left out
        assertThat(day.refunds()).containsExactly(
                new Gateway.Gave("rfnd_EXAMPLE0001", "pay_EXAMPLE0100", new BigDecimal("547.00"), Gateway.Sending.SENT,
                        Instant.ofEpochSecond(at)),
                new Gateway.Gave("rfnd_EXAMPLE0002", "pay_EXAMPLE0007", new BigDecimal("25.00"),
                        Gateway.Sending.PENDING, Instant.ofEpochSecond(at)));
        // only money that reached the bank
        assertThat(day.settlements()).containsExactly(new Gateway.Settled("setl_EXAMPLE0001",
                new BigDecimal("9800.00"), new BigDecimal("200.00"), Instant.ofEpochSecond(at)));
        assertThat(came).extracting(Came::request).containsExactly("GET /v1/payments" + times + "0",
                "GET /v1/payments" + times + "100", "GET /v1/refunds" + times + "0",
                "GET /v1/settlements" + times + "0");

        // a list it cannot read is no match at all
        answers.put("GET /v1/settlements" + times + "0", new Answer(502, "{}"));
        assertThatThrownBy(() -> razorpay.day(from, to)).isInstanceOf(Gateway.Trouble.class)
                .satisfies(e -> assertThat(((Gateway.Trouble) e).status()).isEqualTo(502));
    }

    @Test
    void whatRazorpayTellsIsBelievedOnlyWhenSigned() {
        var payments = mock(Payments.class);
        var mvc = hooks(razorpay(HOOK_SECRET), HOOK_SECRET, payments);
        var paid = """
                {"entity":"event","event":"payment_link.paid","payload":{"payment_link":{"entity":{"id":"plink_EXAMPLE0001","status":"paid"}}}}""";

        assertThat(tell(mvc, paid, sign(paid, "another-secret"), "evt_EXAMPLE0001")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(tell(mvc, paid, null, "evt_EXAMPLE0001")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(tell(mvc, paid + " ", sign(paid, HOOK_SECRET), "evt_EXAMPLE0001")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(payments);

        assertThat(tell(mvc, paid, sign(paid, HOOK_SECRET), "evt_EXAMPLE0001")).hasStatusOk();
        verify(payments).heard("evt_EXAMPLE0001", "payment_link.paid", "plink_EXAMPLE0001");

        var refunded = """
                {"event":"refund.processed","payload":{"refund":{"entity":{"id":"rfnd_EXAMPLE0001"}}}}""";
        // a number of a message that is not one of Razorpay's is not kept
        assertThat(tell(mvc, refunded, sign(refunded, HOOK_SECRET), "evt EXAMPLE")).hasStatusOk();
        verify(payments).heard(null, "refund.processed", "rfnd_EXAMPLE0001", Gateway.Sending.SENT);

        var failed = """
                {"event":"refund.failed","payload":{"refund":{"entity":{"id":"rfnd_EXAMPLE0002"}}}}""";
        assertThat(tell(mvc, failed, sign(failed, HOOK_SECRET), "evt_EXAMPLE0003")).hasStatusOk();
        verify(payments).heard("evt_EXAMPLE0003", "refund.failed", "rfnd_EXAMPLE0002", Gateway.Sending.FAILED);

        // what the shop does not need is answered all the same
        var other = """
                {"event":"payment.captured","payload":{"payment":{"entity":{"id":"pay_EXAMPLE0001"}}}}""";
        assertThat(tell(mvc, other, sign(other, HOOK_SECRET), "evt_EXAMPLE0004")).hasStatusOk();
        var odd = """
                {"event":"payment_link.paid","payload":{"payment_link":{"entity":{"id":"../../admin"}}}}""";
        assertThat(tell(mvc, odd, sign(odd, HOOK_SECRET), "evt_EXAMPLE0005")).hasStatusOk();
        verifyNoMoreInteractions(payments);
    }

    @Test
    void nothingIsThereWithoutRazorpayAndItsSecret() {
        var paid = """
                {"event":"payment_link.paid","payload":{"payment_link":{"entity":{"id":"plink_EXAMPLE0001"}}}}""";
        var payments = mock(Payments.class);
        assertThat(tell(hooks(new Pretend(), HOOK_SECRET, payments), paid, sign(paid, HOOK_SECRET), "evt_1"))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(tell(hooks(new Gateway.Off(), HOOK_SECRET, payments), paid, sign(paid, HOOK_SECRET), "evt_1"))
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(tell(hooks(razorpay(""), "", payments), paid, sign(paid, ""), "evt_1"))
                .hasStatus(HttpStatus.NOT_FOUND);
        verifyNoInteractions(payments);
    }

    @Test
    void aSignatureIsTheHmacOfTheWholeBody() {
        var body = "{\"event\":\"payment_link.paid\"}".getBytes(UTF_8);
        assertThat(Razorpay.signed(body, sign(new String(body, UTF_8), HOOK_SECRET), HOOK_SECRET)).isTrue();
        assertThat(Razorpay.signed(body, sign(new String(body, UTF_8), HOOK_SECRET).toUpperCase(), HOOK_SECRET))
                .isTrue();
        assertThat(Razorpay.signed(body, sign(new String(body, UTF_8) + " ", HOOK_SECRET), HOOK_SECRET)).isFalse();
        assertThat(Razorpay.signed(body, "", HOOK_SECRET)).isFalse();
    }

    private Razorpay razorpay(String hookSecret) {
        return new Razorpay(new PaymentSetup(KEY, SECRET, hookSecret, "https://api.razorpay.com"), json);
    }

    private MockMvcTester hooks(Gateway gateway, String hookSecret, Payments payments) {
        var setup = new PaymentSetup(KEY, SECRET, hookSecret, "https://api.razorpay.com");
        return MockMvcTester.of(new RazorpayHooks(gateway, setup, payments, json));
    }

    private static MvcTestResult tell(MockMvcTester mvc, String body, @Nullable String signature, String event) {
        var request = mvc.post().uri("/api/shop/payments/razorpay").contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(UTF_8)).header("X-Razorpay-Event-Id", event);
        return (signature == null ? request : request.header("X-Razorpay-Signature", signature)).exchange();
    }

    private static String sign(String body, String secret) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.isEmpty() ? new byte[1] : secret.getBytes(UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body.getBytes(UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
