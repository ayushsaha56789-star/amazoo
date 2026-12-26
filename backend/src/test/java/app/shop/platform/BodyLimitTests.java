package app.shop.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;

import app.shop.ShopTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a person may send at once: too much is refused before anything reads it, and else it is read here, once, and
 * handed on whole.
 */
@ShopTest
class BodyLimitTests {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String FORM = MediaType.APPLICATION_FORM_URLENCODED_VALUE;
    private static final String FILES = "multipart/form-data; boundary=x";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    BodyLimit limit;

    @Autowired
    JsonMapper json;

    @Test
    @Transactional
    void aShopperMaySendSixtyFourKilobytesAtOnceAndNoMore() throws Exception {
        // a search that found nothing, padded with spaces to just the most a shopper sends, arrives whole
        var most = mvc.post().uri("/api/shop/missed").contentType(MediaType.APPLICATION_JSON)
                .content(missed(BodyLimit.FROM_SHOPPERS)).exchange();
        assertThat(most).hasStatus(HttpStatus.NO_CONTENT);
        var more = mvc.post().uri("/api/shop/missed").contentType(MediaType.APPLICATION_JSON)
                .content(missed(BodyLimit.FROM_SHOPPERS + 1)).exchange();
        refused(more.getResponse(), HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
    }

    @Test
    void theStaffMaySendAMegabyteAtOnceAndNoMore() throws Exception {
        handedOn(request("/api/admin/products", JSON, BodyLimit.FROM_STAFF, false));
        handedOn(request("/api/staff/sign-in", JSON, BodyLimit.FROM_STAFF, false));
        // a seller works on the admin website too
        handedOn(request("/api/seller/products", JSON, BodyLimit.FROM_STAFF, false));
        refused(answered(request("/api/seller/products", JSON, BodyLimit.FROM_STAFF + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        refused(answered(request("/api/admin/products", JSON, BodyLimit.FROM_STAFF + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        // an address that only starts like the staff's is a shopper's
        refused(answered(request("/api/administration", JSON, BodyLimit.FROM_SHOPPERS + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
    }

    @Test
    void whatDoesNotSayItsLengthIsCountedAsItComesAndHandedOnWhole() throws Exception {
        refused(answered(request("/api/shop/orders", JSON, BodyLimit.FROM_SHOPPERS + 1, true)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        var most = handedOn(request("/api/shop/orders", JSON, BodyLimit.FROM_SHOPPERS, true));
        assertThat(most.getContentLengthLong()).isEqualTo(BodyLimit.FROM_SHOPPERS);
        assertThat(most.getInputStream().readAllBytes()).hasSize(BodyLimit.FROM_SHOPPERS);
        assertThat(most.getInputStream().isFinished()).isTrue();
        // read as words, they come out as they went in
        var words = "{\"q\":\"chai mug ₹298\"}";
        var request = new MockHttpServletRequest("POST", "/api/shop/missed");
        request.setContentType(JSON);
        request.setContent(words.getBytes(StandardCharsets.UTF_8));
        assertThat(handedOn(request).getReader().readLine()).isEqualTo(words);
    }

    @Test
    void theServerReadsFormsAndFilesItselfSoTheyMustSayTheirLength() throws Exception {
        // a form that says its length goes on as it came, for the server to read its fields
        var form = request("/api/shop/missed", FORM, 6, false);
        assertThat(handedOn(form)).isSameAs(form);
        refused(answered(request("/api/shop/missed", FORM, 6, true)), HttpStatus.LENGTH_REQUIRED,
                BodyLimit.NO_LENGTH);
        refused(answered(request("/api/shop/missed", FORM, BodyLimit.FROM_SHOPPERS + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        // files from a shopper are as small as anything else a shopper sends
        refused(answered(request("/api/shop/missed", FILES, BodyLimit.FROM_SHOPPERS + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        // but photos and films for the products keep the server's own limit
        var film = request("/api/admin/products/1/videos", FILES, BodyLimit.FROM_STAFF + 1, true);
        assertThat(handedOn(film)).isSameAs(film);
        // also those a seller sends for their own
        var photo = request("/api/seller/products/1/photos", FILES, BodyLimit.FROM_STAFF + 1, false);
        assertThat(handedOn(photo)).isSameAs(photo);
        var model = request("/api/seller/products/1/model", FILES, BodyLimit.FROM_STAFF + 1, true);
        assertThat(handedOn(model)).isSameAs(model);
        // but not files to an address that only starts like a seller's
        refused(answered(request("/api/sellers/1/photos", FILES, BodyLimit.FROM_SHOPPERS + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
    }

    @Test
    void thePhotoOfAReviewMayBeFourMegabytes() throws Exception {
        var photos = "/api/shop/reviews/chai-mug-320-ml/photos";
        var most = handedOn(request(photos, "image/jpeg", BodyLimit.REVIEW_PHOTO, false));
        assertThat(most.getInputStream().readAllBytes()).hasSize(BodyLimit.REVIEW_PHOTO);
        refused(answered(request(photos, "image/jpeg", BodyLimit.REVIEW_PHOTO + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        refused(answered(request(photos, "image/webp", BodyLimit.REVIEW_PHOTO + 1, true)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        // anything else, also to the same address, is as small as all a shopper sends
        refused(answered(request(photos, JSON, BodyLimit.FROM_SHOPPERS + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        refused(answered(request("/api/shop/reviews/chai-mug-320-ml", "image/jpeg", BodyLimit.FROM_SHOPPERS + 1,
                false)), HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
        refused(answered(request("/api/shop/reviews/a/b/photos", "image/jpeg", BodyLimit.FROM_SHOPPERS + 1, false)),
                HttpStatus.CONTENT_TOO_LARGE, BodyLimit.TOO_LARGE);
    }

    @Test
    void theClockOfTheWatchStartsOnceTheBodyHasArrived(@Autowired List<Filter> filters) {
        assertThat(filters).extracting(f -> f.getClass().getSimpleName()).containsSubsequence("BodyLimit", "Timing");
    }

    /** Sends "request" through the limit, which must hand it on; returns what it handed on. */
    private HttpServletRequest handedOn(MockHttpServletRequest request) throws Exception {
        var chain = new MockFilterChain();
        limit.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).as("handed on").isNotNull();
        return (HttpServletRequest) Objects.requireNonNull(chain.getRequest());
    }

    /** Sends "request" through the limit, which must answer it itself; returns the answer. */
    private MockHttpServletResponse answered(MockHttpServletRequest request) throws Exception {
        var answer = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        limit.doFilter(request, answer, chain);
        assertThat(chain.getRequest()).as("handed on").isNull();
        return answer;
    }

    private void refused(MockHttpServletResponse answer, HttpStatus status, String detail) throws Exception {
        assertThat(answer.getStatus()).isEqualTo(status.value());
        assertThat(answer.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        var problem = json.readTree(answer.getContentAsByteArray());
        assertThat(problem.get("status").asInt()).isEqualTo(status.value());
        assertThat(problem.get("title").asString()).isEqualTo(status.getReasonPhrase());
        assertThat(problem.get("detail").asString()).isEqualTo(detail);
    }

    /** A request that sends "size" bytes of "type" to "path": saying how many first, or "inPieces" without. */
    private static MockHttpServletRequest request(String path, String type, int size, boolean inPieces) {
        var request = inPieces ? new InPieces(path) : new MockHttpServletRequest("POST", path);
        request.setContentType(type);
        request.setContent(new byte[size]);
        return request;
    }

    /** A search that found nothing, padded with spaces to "size" bytes. */
    private static byte[] missed(int size) {
        var words = "{\"q\":\"vbnm\"";
        return (words + " ".repeat(size - words.length() - 1) + "}").getBytes(StandardCharsets.UTF_8);
    }

    /** A request sent in pieces, which does not say its length first. */
    static final class InPieces extends MockHttpServletRequest {

        InPieces(String path) {
            super("POST", path);
            addHeader(HttpHeaders.TRANSFER_ENCODING, "chunked");
        }

        @Override
        public int getContentLength() {
            return -1;
        }

        @Override
        public long getContentLengthLong() {
            return -1;
        }
    }
}
