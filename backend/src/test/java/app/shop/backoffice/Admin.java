package app.shop.backoffice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import javax.imageio.ImageIO;

import app.shop.staff.Role;
import app.shop.staff.SignedIn;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Requests to the admin server, as a member of the staff who has done both steps of signing in, or as nobody at all.
 * Each member is a new account, so the log can be checked for who did what.
 */
final class Admin {

    static final String API = "/api/admin";

    private final MockMvcTester mvc;
    private final JsonMapper json;
    private final JdbcClient jdbc;
    private final @Nullable MockHttpSession session;
    private final String api;

    private Admin(MockMvcTester mvc, JsonMapper json, JdbcClient jdbc, @Nullable MockHttpSession session) {
        this(mvc, json, jdbc, session, API);
    }

    private Admin(MockMvcTester mvc, JsonMapper json, JdbcClient jdbc, @Nullable MockHttpSession session, String api) {
        this.mvc = mvc;
        this.json = json;
        this.jdbc = jdbc;
        this.session = session;
        this.api = api;
    }

    /** An owner, who may do everything. */
    static Admin owner(MockMvcTester mvc, JsonMapper json, JdbcClient jdbc) {
        return new Admin(mvc, json, jdbc, SignedIn.as(jdbc, Role.OWNER));
    }

    /** Somebody else with only these kinds of work. Without any they may only look. */
    Admin with(Role... roles) {
        return new Admin(mvc, json, jdbc, SignedIn.as(jdbc, roles), api);
    }

    /** A seller's account, signed in, on the seller's own addresses under /api/seller. */
    static Admin seller(MockMvcTester mvc, JsonMapper json, JdbcClient jdbc, MockHttpSession session) {
        return new Admin(mvc, json, jdbc, session, "/api/seller");
    }

    /** The same account on the addresses of the shop's own staff, under /api/admin. */
    Admin onAdmin() {
        return new Admin(mvc, json, jdbc, session, API);
    }

    /** Somebody who has not signed in. */
    Admin nobody() {
        return new Admin(mvc, json, jdbc, null, api);
    }

    /** The id of this account, as the log names it. */
    long account() {
        return SignedIn.account(Objects.requireNonNull(session, "nobody has no account"));
    }

    MvcTestResult send(HttpMethod method, String path, @Nullable Object body) {
        return send(method, path, body, true);
    }

    /** As a page of another website would send it: without the token that only the admin website can read. */
    MvcTestResult sendWithoutToken(HttpMethod method, String path, @Nullable Object body) {
        return send(method, path, body, false);
    }

    private MvcTestResult send(HttpMethod method, String path, @Nullable Object body, boolean token) {
        var request = mvc.method(method).uri(api + path);
        if (session != null) {
            request.session(session);
        }
        if (token && method != HttpMethod.GET) {
            request.with(csrf());
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return request.exchange();
    }

    JsonNode get(String path) {
        return ok(HttpMethod.GET, path, null);
    }

    JsonNode post(String path, Object body) {
        return ok(HttpMethod.POST, path, body);
    }

    JsonNode put(String path, Object body) {
        return ok(HttpMethod.PUT, path, body);
    }

    JsonNode delete(String path) {
        return ok(HttpMethod.DELETE, path, null);
    }

    /** The message of a field that the server refused, after making sure it was refused. */
    String refused(HttpMethod method, String path, @Nullable Object body, String field) {
        var answer = send(method, path, body);
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var message = read(answer).path("fields").path(field);
        assertThat(message.isMissingNode())
                .as("a message for %s in %s", field,
                        new String(answer.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .isFalse();
        return message.asString();
    }

    JsonNode upload(String path, byte[] file, Map<String, String> fields) {
        var answer = sendFile(path, file, fields);
        assertThat(answer).hasStatusOk();
        return read(answer);
    }

    /** A file sent as the admin website sends it, in a form with these fields; the answer as it came. */
    MvcTestResult sendFile(String path, byte[] file, Map<String, String> fields) {
        var request = mvc.post().uri(api + path).multipart().file("file", file);
        fields.forEach((name, value) -> request.param(name, value));
        if (session != null) {
            request.session(session);
        }
        return request.with(csrf()).exchange();
    }

    /** The message of a field of a file that the server refused, after making sure it was refused. */
    String refusedFile(String path, byte[] file, Map<String, String> fields, String field) {
        var answer = sendFile(path, file, fields);
        assertThat(answer).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        var message = read(answer).path("fields").path(field);
        assertThat(message.isMissingNode()).as("a message for %s", field).isFalse();
        return message.asString();
    }

    JsonNode read(MvcTestResult answer) {
        return json.readTree(answer.getResponse().getContentAsByteArray());
    }

    private JsonNode ok(HttpMethod method, String path, @Nullable Object body) {
        var answer = send(method, path, body);
        assertThat(answer).hasStatusOk();
        return read(answer);
    }

    static Stream<JsonNode> each(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }

    static List<String> strings(JsonNode array) {
        return each(array).map(JsonNode::asString).toList();
    }

    /** A photo as small as the shop takes them: 600 by 600 pixels, in one colour. */
    static byte[] photo(Color colour) {
        var image = new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB);
        var paint = image.createGraphics();
        paint.setColor(colour);
        paint.fillRect(0, 0, 600, 600);
        paint.dispose();
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
