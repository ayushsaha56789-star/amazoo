package app.shop.watch;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

/**
 * One thing the watch noticed, before it is kept: what it was, and where. Never with a person's data in it: numbers,
 * email and web addresses, anything in quotes and the rows of the database are blanked out of every message, because
 * what is kept here is mailed to the owners and shown in the admin. The server's own log keeps the whole message, on
 * the server only.
 *
 * @param what  such as "IllegalStateException, because of PSQLException", or "Took more than 3 seconds"
 * @param place where it happened, as people find it: the request, such as "POST /api/shop/orders", or else the code
 * @param code  the first line of the shop's own code it went through, such as "Orders.place"; for a failure in a page,
 *              its words and the first place in the files of the shop; empty when none
 * @param sample the messages, and the lines of the shop's code it went through
 */
record Noticed(Watch.Kind kind, String what, String place, String code, String sample, Instant at) {

    /** The most of one message that is kept. */
    private static final int LONGEST = 300;

    /** The most lines of code kept for a failure, and for each failure that caused it. */
    private static final int LINES = 8;
    private static final int CAUSE_LINES = 3;
    private static final int LONGEST_SAMPLE = 4000;

    private static final String SHOP = "app.shop.";
    private static final String WATCH = "app.shop.watch.";

    /** The most of one message that is looked at: what comes after it could only be cut off later. */
    private static final int LOOKED_AT = 2000;

    /**
     * What is blanked out, in this order: what could be a person's, or lead to one. First what PostgreSQL says of a row
     * (its values, and where in the database), but for the key that a row had twice: its values are blanked out below.
     * An email address starts only where a word does, so that one look goes through a message once.
     */
    private static final Pattern FAILING_ROW = Pattern.compile("\\bFailing row contains\\b[^\\n]*");
    private static final Pattern DETAIL = Pattern.compile("\\b(Detail|Where):(?!\\s*Key \\()[^\\n]*");
    private static final Pattern EMAIL = Pattern
            .compile("(?<![^\\s@\"'`<>()\\[\\],;:])[^\\s@\"'`<>()\\[\\],;:]++@[^\\s@\"'`<>()\\[\\],;:]++");
    private static final Pattern WEB = Pattern.compile("(?i)\\b(?:https?|ftp)://[^\\s)\\]>\"'`]+");
    private static final Pattern QUOTED = Pattern.compile("'[^']*'|\"[^\"]*\"|`[^`]*`");
    private static final Pattern VALUES = Pattern.compile("=\\([^)]*\\)");
    private static final Pattern UUID = Pattern
            .compile("(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern IP4 = Pattern.compile("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b");
    private static final Pattern IP6 = Pattern.compile("(?i)\\b[0-9a-f]{0,4}(?::[0-9a-f]{0,4}){2,7}\\b");
    private static final Pattern NUMBER = Pattern.compile("\\d{4,}");
    private static final String BLANK = "…";

    /** How much of what a page told is looked at, at most: anyone may send it. */
    private static final int LONGEST_TOLD = 1000;

    /**
     * The name of a failure in a page, such as "TypeError", and the number Angular gives its own, such as "NG0203": of
     * what a page told, only these go in an email, and the name only when it is one of {@link #FAILURES}.
     */
    private static final Pattern PAGE_FAILURE = Pattern.compile("(?:[A-Z][A-Za-z]{0,40})?Error");
    private static final Pattern ANGULAR = Pattern.compile(":\\s*(NG0\\d{3,4})\\b");

    /**
     * The names of the failures a page may tell of: those of JavaScript, of the browser and of the libraries of the
     * shop. Anyone may send a name, so any other one is "An error in a page": no stranger writes in the owners' email.
     */
    static final Set<String> FAILURES = Set.of("Error", "AggregateError", "EvalError", "InternalError", "RangeError",
            "ReferenceError", "SyntaxError", "TypeError", "URIError", "DataCloneError", "InvalidStateError",
            "NotAllowedError", "NotFoundError", "NotSupportedError", "QuotaExceededError", "SecurityError",
            "EmptyError", "UnsubscriptionError");

    /**
     * The patterns of the pages of the shop, as in frontend/projects/shop/src/app/app.routes.ts; "/" is also a page
     * found another way, such as a department or the videos. Any other one is "A page", for the same reason.
     */
    static final Set<String> PAGES = Set.of("/", "/p/:slug", "/wishlist", "/orders", "/orders/:number", "/complaints",
            "/complaints/new", "/complaints/:number", "/reviews", "/review/:slug", "/cart", "/checkout", "/account",
            "/account/delete", "/help", "/returns", "/terms", "/privacy", "/how-we-sort", "/sell", "/seller/:id",
            "/app", "/trouble", "/list/:token", "/**");

    /**
     * A place in the files the build of the shop makes, such as "/main-QSB2SOWM.js:1:2345" in a browser, or
     * "/chunk-34NZG23U.mjs:3:120" on the server that makes the pages. Nothing else of the lines a page told is kept.
     */
    private static final Pattern POSITION = Pattern.compile("/(?:(?:main|polyfills)(?:-[A-Za-z0-9_-]{8})?\\.js"
            + "|chunk-[A-Za-z0-9_-]{8}\\.m?js|(?:server|main\\.server|polyfills\\.server)\\.mjs):\\d{1,7}:\\d{1,7}");
    private static final String AT = "    at ";

    /** What makes two the same, so that they are one row however often they happen. */
    String key() {
        try {
            var hash = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\n", kind.name(), what, place, code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A failure the server wrote in its log: "message" is the line of the log, "thrown" the failure with it, if any,
     * "logger" who wrote it, and "route" the request it happened in, if any.
     */
    static Noticed failure(String message, @Nullable Throwable thrown, String logger, @Nullable String route,
            Instant at) {
        var code = thrown == null ? "" : code(thrown);
        var what = thrown == null ? firstLine(blank(message)) : what(thrown);
        var place = route != null ? route : !code.isEmpty() ? code : simple(logger);
        var sample = new StringBuilder(blank(message));
        if (thrown != null) {
            lines(sample, thrown, LINES, "");
        }
        return new Noticed(Watch.Kind.FAILURE, what, place, code, cut(sample.toString(), LONGEST_SAMPLE), at);
    }

    /** A request that took longer than it may. */
    static Noticed slow(String route, Duration took, Duration limit, Instant at) {
        return new Noticed(Watch.Kind.SLOW, "Took more than " + seconds(limit), route, "",
                "Took " + seconds(took) + ".", at);
    }

    /** Something the watch looks at by itself that is not as it should be, such as a disk that is almost full. */
    static Noticed check(String what, String place, String sample, Instant at) {
        return new Noticed(Watch.Kind.CHECK, what, place, "", sample, at);
    }

    /** An owner asked for a test, to see that the emails about problems arrive. */
    static Noticed test(Instant at) {
        return new Noticed(Watch.Kind.TEST, "A test of the emails about problems", "The Problems page of the admin", "",
                "An owner asked for this test. Nothing is wrong.", at);
    }

    /**
     * Something went wrong in a page of the shop, as the page told it: in a shopper's browser, or while the server made
     * the page ("made"). Anyone may send this, so little of it is taken: the name of the failure, the pattern of the
     * page, and places in the files of the shop. Its words are blanked out like any other, and stay out of the emails.
     */
    static Noticed page(@Nullable String message, @Nullable String route, @Nullable String lines, boolean made,
            Instant at) {
        var told = message == null ? "" : cut(message.strip(), LONGEST_TOLD);
        var page = route != null && PAGES.contains(route) ? "Page " + route : "A page";
        var place = page + (made ? ", while the server made it" : ", in a shopper's browser");
        var words = blank(told);
        var positions = positions(lines);
        var sample = new StringBuilder(words.isEmpty() ? "The page gave no words." : words);
        positions.forEach(position -> sample.append('\n').append(AT).append(position));
        // the same words at the same place are the same problem; a new build of the shop has new places
        var code = words + (positions.isEmpty() ? "" : "\n" + positions.getFirst());
        return new Noticed(Watch.Kind.PAGE, pageFailure(told), place, code, cut(sample.toString(), LONGEST_SAMPLE), at);
    }

    /** Such as "TypeError in a page", or "Error NG0203 in a page"; else "An error in a page". */
    private static String pageFailure(String told) {
        var name = PAGE_FAILURE.matcher(told);
        if (!name.lookingAt() || name.end() < told.length() && told.charAt(name.end()) != ':'
                || !FAILURES.contains(name.group())) {
            return "An error in a page";
        }
        var angular = ANGULAR.matcher(told).region(name.end(), told.length());
        return name.group() + (angular.lookingAt() ? " " + angular.group(1) : "") + " in a page";
    }

    /** The places in the files of the shop a page told of, at most 8: every other line is left out. */
    private static List<String> positions(@Nullable String lines) {
        return lines == null ? List.of() : lines.lines().map(String::strip)
                .filter(line -> POSITION.matcher(line).matches())
                .limit(LINES)
                .toList();
    }

    /** Whether a line of the sample of a failure in a page is a place in the files of the shop. */
    static boolean position(String line) {
        return line.startsWith(AT) && POSITION.matcher(line.substring(AT.length())).matches();
    }

    /**
     * A message without anything that could be a person's: numbers, addresses, what is in quotes, and the rows of the
     * database. Of a long message only the start is looked at.
     */
    static String blank(@Nullable String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        var whole = message.length() <= LOOKED_AT;
        var text = whole ? message : wholeWords(message.substring(0, LOOKED_AT));
        text = FAILING_ROW.matcher(text).replaceAll("Failing row contains " + BLANK);
        text = DETAIL.matcher(text).replaceAll("$1: " + BLANK);
        if (!whole) {
            // a quote that was cut through is closed, so that what is left of it is blanked out like any other
            text = text + closing(text) + BLANK;
        }
        text = EMAIL.matcher(text).replaceAll(BLANK + "@" + BLANK);
        text = WEB.matcher(text).replaceAll(BLANK);
        text = QUOTED.matcher(text).replaceAll(m -> m.group().charAt(0) + BLANK + m.group().charAt(0));
        text = VALUES.matcher(text).replaceAll("=(" + BLANK + ")");
        text = UUID.matcher(text).replaceAll(BLANK);
        text = IP4.matcher(text).replaceAll(BLANK);
        text = IP6.matcher(text).replaceAll(m -> m.group().chars().filter(c -> c == ':').count() >= 2
                && m.group().chars().anyMatch(Character::isLetterOrDigit) ? BLANK : m.group());
        text = NUMBER.matcher(text).replaceAll(BLANK);
        return cut(text.strip(), LONGEST);
    }

    /** "text" without the word at its end, which was cut through: it could be part of a number or of an address. */
    private static String wholeWords(String text) {
        var end = text.length();
        while (end > 0 && !Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return end > 0 ? text.substring(0, end) : text;
    }

    /** The mark that closes the quote still open at the end of "text", as {@link #QUOTED} pairs them; or "". */
    private static String closing(String text) {
        var open = (char) 0;
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            if (open == 0 ? c == '\'' || c == '"' || c == '`' : c == open) {
                open = open == 0 ? c : 0;
            }
        }
        return open == 0 ? "" : String.valueOf(open);
    }

    /** The name of a failure, and of the first one that caused it, if another. */
    private static String what(Throwable thrown) {
        var root = root(thrown);
        var name = thrown.getClass().getSimpleName();
        return root == thrown ? name : name + ", because of " + root.getClass().getSimpleName();
    }

    /** The first line of the shop's own code a failure went through, without its line number, such as "Orders.place". */
    private static String code(Throwable thrown) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var failure = thrown; failure != null && seen.add(failure); failure = failure.getCause()) {
            for (var line : failure.getStackTrace()) {
                if (ours(line)) {
                    return simple(line.getClassName()) + "." + line.getMethodName();
                }
            }
        }
        return "";
    }

    /** Writes a failure and those that caused it, each with its message and a few lines of the shop's code. */
    private static void lines(StringBuilder sample, Throwable thrown, int most, String before) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        var failure = thrown;
        var lines = most;
        var prefix = before;
        while (failure != null && seen.add(failure)) {
            sample.append(sample.isEmpty() ? "" : "\n").append(prefix).append(failure.getClass().getSimpleName());
            var message = blank(failure.getMessage());
            if (!message.isEmpty()) {
                sample.append(": ").append(message);
            }
            var ours = new ArrayList<StackTraceElement>();
            for (var line : failure.getStackTrace()) {
                if (ours(line) && ours.size() < lines) {
                    ours.add(line);
                }
            }
            if (ours.isEmpty() && failure.getStackTrace().length > 0) {
                ours.add(failure.getStackTrace()[0]);
            }
            for (var line : ours) {
                sample.append("\n    at ").append(line.getClassName()).append('.').append(line.getMethodName())
                        .append(line.getLineNumber() > 0 ? ":" + line.getLineNumber() : "");
            }
            failure = failure.getCause();
            lines = CAUSE_LINES;
            prefix = "Because of: ";
        }
    }

    private static Throwable root(Throwable thrown) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        var root = thrown;
        while (root.getCause() != null && seen.add(root)) {
            root = root.getCause();
        }
        return root;
    }

    private static boolean ours(StackTraceElement line) {
        var name = line.getClassName();
        return name.startsWith(SHOP) && !name.startsWith(WATCH) && !name.contains("$$");
    }

    private static String simple(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String firstLine(String text) {
        var end = text.indexOf('\n');
        var line = end < 0 ? text : text.substring(0, end);
        return line.isBlank() ? "A failure without words" : cut(line, 150);
    }

    private static String cut(String text, int most) {
        return text.length() <= most ? text : text.substring(0, most - 1) + BLANK;
    }

    /** Such as "3 seconds", or "4.2 seconds". */
    static String seconds(Duration took) {
        var tenths = took.toMillis() / 100;
        var whole = tenths % 10 == 0;
        var text = whole ? String.valueOf(tenths / 10) : String.format(Locale.ENGLISH, "%.1f", tenths / 10.0);
        return text + (tenths == 10 ? " second" : " seconds");
    }
}
