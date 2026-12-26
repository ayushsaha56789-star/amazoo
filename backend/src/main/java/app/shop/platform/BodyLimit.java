package app.shop.platform;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes in what a person sends before anything else looks at it, and refuses more than the shop takes at once: 64 KB
 * from shoppers, who only send a few words, 4 MB for the photo of a review, and 1 MB from the staff and the sellers on
 * the admin website. The photos, films and 3D models they send for products keep the server's own limit
 * (spring.servlet.multipart). The server reads forms
 * and files itself while it answers, so they must say their length first, as browsers do; everything else is read
 * here and handed on whole. So the clock of the watch module starts once all of it has arrived, and a slow line does
 * not count as a slow shop. The server in front of the shop has limits of its own (infra/server/Caddyfile).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class BodyLimit extends OncePerRequestFilter {

    /** The most a shopper sends at once, and the most the staff do. */
    static final int FROM_SHOPPERS = 64 * 1024;
    static final int FROM_STAFF = 1024 * 1024;
    /** A photo of a review, sent as it is: the shopper's browser makes it smaller first. */
    static final int REVIEW_PHOTO = 4 * 1024 * 1024;
    private static final Pattern REVIEW_PHOTOS = Pattern.compile("/api/shop/reviews/[^/]+/photos");
    static final String TOO_LARGE = "This is too large to send at once.";
    static final String NO_LENGTH = "Please say how long this is first.";

    private final JsonMapper json;

    BodyLimit(JsonMapper json) {
        this.json = json;
    }

    /** Nothing to read: no length, or one of nothing, and not sent in pieces either. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getContentLengthLong() <= 0 && request.getHeader(HttpHeaders.TRANSFER_ENCODING) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var path = request.getRequestURI();
        var type = Objects.requireNonNullElse(request.getContentType(), "").toLowerCase(Locale.ROOT);
        var files = type.startsWith("multipart/");
        var products = path.startsWith("/api/admin/") || path.startsWith("/api/seller/");
        if (files && products) {
            // photos, films and 3D models for the products
            chain.doFilter(request, response);
            return;
        }
        var most = products || path.startsWith("/api/staff/") ? FROM_STAFF
                : type.startsWith("image/") && REVIEW_PHOTOS.matcher(path).matches() ? REVIEW_PHOTO : FROM_SHOPPERS;
        var length = request.getContentLengthLong();
        if (length > most) {
            refuse(response, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
        } else if (files || type.startsWith(MediaType.APPLICATION_FORM_URLENCODED_VALUE)) {
            // the server reads these itself, and never more than the length they said
            if (length < 0) {
                refuse(response, HttpStatus.LENGTH_REQUIRED, NO_LENGTH);
            } else {
                chain.doFilter(request, response);
            }
        } else {
            byte[] body;
            try {
                body = request.getInputStream().readNBytes(most + 1);
            } catch (IOException e) {
                // the sender went, or stopped halfway
                response.setStatus(HttpStatus.BAD_REQUEST.value());
                return;
            }
            if (body.length > most) {
                refuse(response, HttpStatus.CONTENT_TOO_LARGE, TOO_LARGE);
            } else {
                chain.doFilter(new Read(request, body), response);
            }
        }
    }

    /** Answers in the shape of every other refusal (see {@link Problems}). */
    private void refuse(HttpServletResponse response, HttpStatus status, String detail) throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("type", "about:blank");
        body.put("title", status.getReasonPhrase());
        body.put("status", status.value());
        body.put("detail", detail);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), body);
    }

    /** The request, its body read already: whoever reads it next reads what was taken in. */
    private static final class Read extends HttpServletRequestWrapper {

        private final int length;
        private final ServletInputStream in;
        private @Nullable BufferedReader reader;

        Read(HttpServletRequest request, byte[] body) {
            super(request);
            this.length = body.length;
            this.in = new Kept(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return in;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            if (reader == null) {
                var charset = getCharacterEncoding();
                reader = new BufferedReader(charset == null ? new InputStreamReader(in, StandardCharsets.UTF_8)
                        : new InputStreamReader(in, charset));
            }
            return reader;
        }

        @Override
        public int getContentLength() {
            return length;
        }

        @Override
        public long getContentLengthLong() {
            return length;
        }
    }

    /** What was taken in, to be read once more. */
    private static final class Kept extends ServletInputStream {

        private final ByteArrayInputStream bytes;

        Kept(byte[] body) {
            this.bytes = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return bytes.read();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            return bytes.read(b, off, len);
        }

        @Override
        public int available() {
            return bytes.available();
        }

        @Override
        public boolean isFinished() {
            return bytes.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException("The body was read already");
        }
    }
}
