package app.shop.messages;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import app.shop.messages.Sending.OutgoingSms;
import app.shop.messages.Sending.Trouble;

import org.jspecify.annotations.Nullable;

/**
 * Sends a text through the web address of an SMS service, as {@link SmsSetup} gives it. Each Indian service asks a
 * little differently, so the address and the body are written with places that are filled for each text:
 *
 * <ul>
 * <li>{to}: the number as 91 and ten digits; {plus}: +91 and ten digits; {ten}: the ten digits alone
 * <li>{text}: the words of the text
 * <li>{template}: its template ID; {sender}: the sender ID (header); {entity}: the ID of the business on the DLT
 * platform
 * <li>{values}: what changes in its words, as the service is to fill them in its template, with | between them;
 * {v1} to {v9}: each of them alone
 * <li>{id}: the same at each try of a text, and another for every other text, for a service that leaves out a text it
 * already took
 * </ul>
 *
 * The answer of the service is never kept nor written in the log: it may repeat the text, and a text may hold a code.
 * Only https carries the key and the texts, but to a service on this very computer, as in the tests.
 */
final class HttpSms implements Sending.SmsService {

    private static final Pattern PLACE = Pattern
            .compile("\\{(to|plus|ten|text|template|sender|entity|values|v[1-9]|id)\\}");
    private static final Pattern HEADER = Pattern.compile("([A-Za-z0-9-]+)\\s*:\\s*(.+)");
    /** This very computer, as the host of a web address: by its name, or as an IPv4 or an IPv6 address. */
    private static final Pattern THIS_COMPUTER = Pattern
            .compile("localhost|127(\\.(25[0-5]|2[0-4][0-9]|1?[0-9]?[0-9])){3}|\\[::1\\]", Pattern.CASE_INSENSITIVE);

    /** How long the service may take to answer, once the text is on its way. */
    static final Duration ANSWER_WITHIN = Duration.ofSeconds(15);

    private final HttpClient http;
    private final Duration answerWithin;
    private final String url;
    private final String body;
    private final String type;
    private final @Nullable String authName;
    private final @Nullable String authValue;
    private final @Nullable Pattern ok;

    HttpSms(SmsSetup setup) {
        this(setup, ANSWER_WITHIN);
    }

    /** Checks the settings: the words of a mistake never repeat them, as they hold the key. */
    HttpSms(SmsSetup setup, Duration answerWithin) {
        this.answerWithin = answerWithin;
        this.url = setup.url().strip();
        var scheme = url.toLowerCase(Locale.ROOT);
        if (scheme.startsWith("http://") && !THIS_COMPUTER.matcher(host(url)).matches()) {
            throw new IllegalArgumentException("SHOP_SMS_URL starts with http://, so anyone on the way could read the"
                    + " key and the codes: it starts with https://.");
        }
        if (!scheme.startsWith("https://") && !scheme.startsWith("http://")) {
            throw new IllegalArgumentException("SHOP_SMS_URL is not a web address: it starts with https://.");
        }
        this.body = setup.body().strip();
        this.type = setup.type().strip();
        var auth = setup.auth().strip();
        if (auth.isEmpty()) {
            this.authName = null;
            this.authValue = null;
        } else {
            var m = HEADER.matcher(auth);
            if (!m.matches()) {
                throw new IllegalArgumentException("SHOP_SMS_AUTH is not a header like \"authorization: the key\".");
            }
            this.authName = m.group(1);
            this.authValue = m.group(2).strip();
        }
        try {
            this.ok = setup.ok().isBlank() ? null : Pattern.compile(setup.ok());
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("SHOP_SMS_OK is not a regular expression.");
        }
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public void send(OutgoingSms sms) throws Trouble {
        var places = places(sms);
        URI address;
        try {
            address = URI.create(fill(url, places, HttpSms::form));
        } catch (IllegalArgumentException e) {
            throw new Trouble("The web address of the SMS service (SHOP_SMS_URL) is not right.");
        }
        var request = HttpRequest.newBuilder(address).timeout(answerWithin);
        try {
            if (body.isEmpty()) {
                request.GET();
            } else {
                boolean json = body.startsWith("{");
                request.header("Content-Type", !type.isEmpty() ? type
                        : json ? "application/json" : "application/x-www-form-urlencoded");
                request.POST(HttpRequest.BodyPublishers.ofString(
                        fill(body, places, json ? HttpSms::json : HttpSms::form), StandardCharsets.UTF_8));
            }
            if (authName != null && authValue != null) {
                request.header(authName, authValue);
            }
        } catch (IllegalArgumentException e) {
            throw new Trouble("A header of the SMS service (SHOP_SMS_AUTH or SHOP_SMS_TYPE) is not allowed.");
        }
        HttpResponse<String> answer;
        try {
            answer = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (HttpConnectTimeoutException e) {
            throw new Trouble("The SMS service could not be reached.");
        } catch (HttpTimeoutException e) {
            // the text was on its way: the service may have taken it all the same
            throw Trouble.maybeSent("The SMS service did not answer in time.");
        } catch (IOException e) {
            throw new Trouble("The SMS service could not be reached.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Trouble("The server stopped while the text was on its way.");
        }
        int status = answer.statusCode();
        if (status < 200 || status > 299) {
            throw new Trouble("The SMS service said no (" + status + "): its key, the sender ID or the template ID may"
                    + " not be right, or the account has no money left.");
        }
        if (ok != null && !ok.matcher(answer.body()).find()) {
            throw new Trouble("The SMS service answered, but not that it took the text (SHOP_SMS_OK): its account may"
                    + " have no money left, or a template ID may not be right.");
        }
    }

    private static Map<String, String> places(OutgoingSms sms) {
        var ten = sms.to().substring(sms.to().length() - 10);
        var places = new HashMap<String, String>();
        places.put("to", "91" + ten);
        places.put("plus", "+91" + ten);
        places.put("ten", ten);
        places.put("text", sms.text());
        places.put("template", sms.template());
        places.put("sender", sms.sender());
        places.put("entity", sms.entity());
        places.put("values", String.join("|", sms.values()));
        for (int i = 1; i <= 9; i++) {
            places.put("v" + i, i <= sms.values().size() ? sms.values().get(i - 1) : "");
        }
        places.put("id", sms.id());
        return places;
    }

    /** The host of a web address, with its port and any name and password before it left out. */
    private static String host(String url) {
        var start = url.indexOf("://") + 3;
        var end = start;
        while (end < url.length() && "/?#\\".indexOf(url.charAt(end)) < 0) {
            end++;
        }
        var host = url.substring(start, end);
        host = host.substring(host.lastIndexOf('@') + 1);
        if (host.startsWith("[")) {
            var close = host.indexOf(']') + 1;
            return close > 0 && (close == host.length() || host.charAt(close) == ':') ? host.substring(0, close) : host;
        }
        var port = host.indexOf(':');
        return port >= 0 ? host.substring(0, port) : host;
    }

    private static String fill(String words, Map<String, String> places, UnaryOperator<String> escape) {
        var m = PLACE.matcher(words);
        var out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(escape.apply(places.getOrDefault(m.group(1), ""))));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String form(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** A value inside the quotes of a JSON string. */
    static String json(String value) {
        var out = new StringBuilder();
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}
