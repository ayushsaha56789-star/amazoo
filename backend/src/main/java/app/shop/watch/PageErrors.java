package app.shop.watch;

import java.io.IOException;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Where a page of the shop tells of a failure: in a shopper's browser, or while the server made the page. Anyone may
 * send this, so little is taken: at most 4 KB, at most 10 a minute from one address and 60 a minute from all, and of
 * that only what fits (see {@link Noticed#page}). The addresses are held for the minute only, to count, and never kept.
 */
@RestController
@RequestMapping("/api/shop")
class PageErrors {

    /**
     * A failure as a page tells of it: its name and words ("what", such as "TypeError: x is not a function"), the
     * pattern of the page ("where", such as "/p/:slug"), the places in the code it went through ("lines", one a line),
     * and whether the server made the page ("made"), or a shopper's browser.
     */
    record PageError(@Nullable String what, @Nullable String where, @Nullable String lines, @Nullable Boolean made) {}

    /** The most a page may send, in bytes. */
    static final int LARGEST = 4096;

    /** How many may come in a minute: from one address, and from all together. */
    static final int FROM_ONE = 10;
    static final int FROM_ALL = 60;

    private final JsonMapper json;
    private final Clock clock;
    private final Limit limit = new Limit();

    PageErrors(JsonMapper json, Clock clock) {
        this.json = json;
        this.clock = clock;
    }

    /** A failure in a page, for the watch; nothing is said back. */
    @PostMapping(path = "/page-error", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "pageError", requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true, content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = PageError.class))),
            responses = @ApiResponse(responseCode = "204", description = "No Content"))
    ResponseEntity<Void> pageError(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > LARGEST) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        var now = clock.instant();
        if (limit.tooMany(request.getRemoteAddr(), now.getEpochSecond() / 60)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build();
        }
        var body = request.getInputStream().readNBytes(LARGEST + 1);
        if (body.length > LARGEST) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
        }
        PageError error;
        try {
            error = json.readValue(body, PageError.class);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().build();
        }
        if (error == null) {
            return ResponseEntity.badRequest().build();
        }
        Caught.add(Noticed.page(error.what(), error.where(), error.lines(), Boolean.TRUE.equals(error.made()), now));
        return ResponseEntity.noContent().build();
    }

    /**
     * Counts what came in one minute, from each address and from all; a new minute starts from nothing. Only the
     * addresses of this minute are held, and at most 60 of them: an address is held only when what it sent is taken.
     */
    static final class Limit {

        private long minute = Long.MIN_VALUE;
        private int all;
        private final Map<String, Integer> from = new HashMap<>();

        /** Whether one more from this address is too many in this minute (counted from 1970). */
        synchronized boolean tooMany(String address, long minute) {
            if (minute != this.minute) {
                this.minute = minute;
                all = 0;
                from.clear();
            }
            if (all >= FROM_ALL || from.merge(address, 1, Integer::sum) > FROM_ONE) {
                return true;
            }
            all++;
            return false;
        }
    }
}
