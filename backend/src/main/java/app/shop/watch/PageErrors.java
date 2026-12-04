package app.shop.watch;

import java.io.IOException;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import app.shop.customer.Networks;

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
 * send this, so little is taken: at most 4 KB, at most 10 a minute from one network and 60 a minute from all, and of
 * that only what fits (see {@link Noticed#page}). A network is heard about a failure once a day, and about at most 3
 * failures a day: the owners hear of a failure when it happened 3 times, so one person alone can neither make them
 * hear of one nor fill the Problems page. Only the server that makes the pages may say that it made one: it asks from
 * inside the shop's own server (see {@link Networks#inside}). The laptop that runs the shop is heard each time. Only
 * hashes of the networks are held, for the minute and the day, in memory, and never kept.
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

    /** How many may come in a minute: from one network, and from all together. */
    static final int FROM_ONE = 10;
    static final int FROM_ALL = 60;

    /** How many failures one network is heard about in a day, and how many networks are held in a day at most. */
    static final int KINDS_A_DAY = 3;
    static final int NETWORKS_A_DAY = 10_000;

    private final JsonMapper json;
    private final Clock clock;
    private final Networks networks;
    private final Limit limit = new Limit();
    private final Told told = new Told();

    PageErrors(JsonMapper json, Clock clock, Networks networks) {
        this.json = json;
        this.clock = clock;
        this.networks = networks;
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
        var address = request.getRemoteAddr();
        var from = networks.of(address);
        if (limit.tooMany(from.asker(), now.getEpochSecond() / 60)) {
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
        // a browser may say that the server made the page; only the server that makes them is believed
        var made = Boolean.TRUE.equals(error.made()) && Networks.inside(address);
        var noticed = Noticed.page(error.what(), error.where(), error.lines(), made, now);
        if (made || from.laptop() || told.first(from.asker(), noticed.key(), now.getEpochSecond() / 86_400)) {
            Caught.add(noticed);
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * Counts what came in one minute, from each network and from all; a new minute starts from nothing. Only hashes of
     * the networks of this minute are held, and at most 60 of them: a network is held only when what it sent is taken.
     */
    static final class Limit {

        private long minute = Long.MIN_VALUE;
        private int all;
        private final Map<String, Integer> from = new HashMap<>();

        /** Whether one more from this network is too many in this minute (counted from 1970). */
        synchronized boolean tooMany(String network, long minute) {
            if (minute != this.minute) {
                this.minute = minute;
                all = 0;
                from.clear();
            }
            if (all >= FROM_ALL || from.merge(network, 1, Integer::sum) > FROM_ONE) {
                return true;
            }
            all++;
            return false;
        }
    }

    /**
     * Which failures each network was heard about today: each once, and at most 3; a new day starts from nothing. Only
     * hashes of the networks and of the failures are held, and at most 10,000 networks: when more tell of failures in
     * a day, the others are heard again the next day.
     */
    static final class Told {

        private long day = Long.MIN_VALUE;
        private final Map<String, Set<String>> heard = new HashMap<>();

        /** Whether the network is heard about this failure ("key") today, counted from 1970: the first time only. */
        synchronized boolean first(String network, String key, long day) {
            if (day != this.day) {
                this.day = day;
                heard.clear();
            }
            var failures = heard.get(network);
            if (failures == null) {
                if (heard.size() >= NETWORKS_A_DAY) {
                    return false;
                }
                failures = new HashSet<>();
                heard.put(network, failures);
            }
            return failures.size() < KINDS_A_DAY && failures.add(key);
        }
    }
}
