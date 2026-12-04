package app.shop.messages;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import app.shop.messages.Sending.OutgoingSms;
import app.shop.messages.Sending.Trouble;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * A text on its way to an SMS service, as its web address and body are written on the server: the places in them are
 * filled for each text, the key goes in a header, and what the service answers says whether it took the text. The
 * service here is a made-up one on this computer.
 */
class HttpSmsTests {

    private static final OutgoingSms SMS = new OutgoingSms("+919800000001",
            "Amazoo: order 123-456-789 is placed. Please pay Rs. 1,299 & say \"thanks\".", "1207100000000000001", "AMAZOO",
            "1201123456789012345", List.of("123-456-789", "Rs. 1,299"), "176485123442");

    record Request(String method, String query, Map<String, String> headers, String body) {}

    HttpServer server;
    final List<Request> requests = new CopyOnWriteArrayList<>();
    volatile int status = 200;
    volatile String answer = "{\"status\": \"success\"}";

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            var body = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            var headers = exchange.getRequestHeaders().entrySet().stream()
                    .collect(Collectors.toMap(e -> e.getKey().toLowerCase(), e -> String.join(",", e.getValue())));
            var query = exchange.getRequestURI().getRawQuery();
            requests.add(new Request(exchange.getRequestMethod(), query == null ? "" : query, headers, body));
            var bytes = answer.getBytes(UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        // a service that takes a second to answer
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/send";
    }

    private static Map<String, String> form(String encoded) {
        return Arrays.stream(encoded.split("&")).map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> URLDecoder.decode(pair[0], UTF_8),
                        pair -> pair.length > 1 ? URLDecoder.decode(pair[1], UTF_8) : ""));
    }

    @Test
    void theWebAddressGetsTheTextInItsPlaces() throws Trouble {
        new HttpSms(new SmsSetup(base() + "?to={to}&plus={plus}&ten={ten}&text={text}&tid={template}&h={sender}"
                + "&pe={entity}&v={values}&one={v1}&two={v2}&nine={v9}&ref={id}", "", "", "", "")).send(SMS);
        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("GET");
            var places = form(request.query());
            assertThat(places).containsEntry("to", "919800000001").containsEntry("plus", "+919800000001")
                    .containsEntry("ten", "9800000001").containsEntry("text", SMS.text())
                    .containsEntry("tid", "1207100000000000001").containsEntry("h", "AMAZOO")
                    .containsEntry("pe", "1201123456789012345").containsEntry("v", "123-456-789|Rs. 1,299")
                    .containsEntry("one", "123-456-789").containsEntry("two", "Rs. 1,299").containsEntry("nine", "")
                    .containsEntry("ref", "176485123442");
        });
    }

    @Test
    void aBodyInJsonWithTheKeyInAHeader() throws Trouble {
        new HttpSms(new SmsSetup(base(), "{\"to\": \"{plus}\", \"message\": \"{text}\", \"template_id\": \"{template}\"}",
                "", "Authorization: Bearer made-up-key", "\"status\"\\s*:\\s*\"success\"")).send(SMS);
        assertThat(requests).singleElement().satisfies(request -> {
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.headers()).containsEntry("content-type", "application/json")
                    .containsEntry("authorization", "Bearer made-up-key");
            var body = JsonMapper.builder().build().readTree(request.body());
            assertThat(body.get("to").asString()).isEqualTo("+919800000001");
            assertThat(body.get("message").asString()).isEqualTo(SMS.text());
            assertThat(body.get("template_id").asString()).isEqualTo("1207100000000000001");
        });
    }

    @Test
    void aBodyAsAFormOrOfTheKindTheServiceAsksFor() throws Trouble {
        new HttpSms(new SmsSetup(base(), "numbers={ten}&message={text}&sender={sender}", "", "", "")).send(SMS);
        new HttpSms(new SmsSetup(base(), "to={to}&message={text}", "text/plain; charset=utf-8", "", "")).send(SMS);
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).headers()).containsEntry("content-type", "application/x-www-form-urlencoded");
        assertThat(form(requests.get(0).body())).containsEntry("numbers", "9800000001")
                .containsEntry("message", SMS.text()).containsEntry("sender", "AMAZOO");
        assertThat(requests.get(1).headers()).containsEntry("content-type", "text/plain; charset=utf-8");
    }

    @Test
    void whatTheServiceDidNotTakeIsTriedAgain() {
        var sms = new HttpSms(new SmsSetup(base() + "?to={to}", "", "", "", "\"status\"\\s*:\\s*\"success\""));
        status = 401;
        assertThatThrownBy(() -> sms.send(SMS)).isInstanceOfSatisfying(Trouble.class, t -> {
            assertThat(t).hasMessageStartingWith("The SMS service said no (401): its key, the sender ID or the"
                    + " template ID may not be right");
            assertThat(t.last()).isFalse();
        });
        status = 200;
        answer = "{\"status\": \"failed\", \"message\": \"No money left\"}";
        assertThatThrownBy(() -> sms.send(SMS)).isInstanceOf(Trouble.class)
                .hasMessageStartingWith("The SMS service answered, but not that it took the text (SHOP_SMS_OK)");
        server.stop(0);
        assertThatThrownBy(() -> sms.send(SMS)).isInstanceOfSatisfying(Trouble.class, t -> {
            assertThat(t).hasMessage("The SMS service could not be reached.");
            assertThat(t.maybeSent()).isFalse();
        });
    }

    @Test
    void aServiceThatDoesNotAnswerInTimeMayHaveTakenTheTextAllTheSame() {
        var sms = new HttpSms(new SmsSetup(base().replace("/send", "/slow") + "?to={to}", "", "", "", ""),
                Duration.ofMillis(200));
        assertThatThrownBy(() -> sms.send(SMS)).isInstanceOfSatisfying(Trouble.class, t -> {
            assertThat(t).hasMessage("The SMS service did not answer in time.");
            assertThat(t.maybeSent()).isTrue();
            assertThat(t.last()).isFalse();
        });
    }

    @Test
    void settingsThatAreNotRightAreToldWithoutTheKey() {
        assertThatThrownBy(() -> new HttpSms(new SmsSetup("ftp://example.com/?key=secret-1", "", "", "", "")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SHOP_SMS_URL is not a web address: it starts with https://.");
        assertThatThrownBy(() -> new HttpSms(new SmsSetup(base(), "", "", "secret-2", "")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SHOP_SMS_AUTH is not a header like \"authorization: the key\".");
        assertThatThrownBy(() -> new HttpSms(new SmsSetup(base(), "", "", "", "(secret-3")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SHOP_SMS_OK is not a regular expression.");
        assertThat(new SmsSetup(base() + "?key=secret-4", "", "", "", "").toString()).doesNotContain("secret-4");
    }

    @Test
    void onlyHttpsCarriesTheKeyButToThisVeryComputer() {
        for (var url : List.of("http://sms.example.com/send?key=secret-5", "HTTP://sms.example.com:80/?key=secret-5",
                "http://localhost@sms.example.com/?key=secret-5", "http://127.0.0.1.example.com/?key=secret-5",
                "http://[::1].example.com/?key=secret-5")) {
            assertThatThrownBy(() -> new HttpSms(new SmsSetup(url, "", "", "", ""))).as(url)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("SHOP_SMS_URL starts with http://, so anyone on the way could read the key and the"
                            + " codes: it starts with https://.");
        }
        for (var url : List.of("https://sms.example.com/send?key=k", "HTTPS://sms.example.com/send",
                "http://localhost:9/send", "http://LOCALHOST/send", "http://127.0.0.1:9/send?to={to}",
                "http://127.12.0.1/send", "http://[::1]:9/send", "http://shop:key@localhost:9/send")) {
            new HttpSms(new SmsSetup(url, "", "", "", ""));
        }
    }

    @Test
    void wordsInsideTheQuotesOfJson() {
        assertThat(HttpSms.json("say \"hi\" \\ to\nall\t\u0001")).isEqualTo("say \\\"hi\\\" \\\\ to\\nall\\t\\u0001");
    }
}
