package app.shop.search;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.shop.search.Found.Repair;
import app.shop.search.Vocabulary.Entry;

import org.jspecify.annotations.Nullable;

/** Reads one search in normal words. What it does not understand it says, and leaves out. */
final class Reader {

    record Reading(List<Wish> wishes, List<Repair> repairs, List<String> leftOut) {

        /** Something was typed, and not one word of it means anything to the shop. */
        boolean hopeless() {
            return wishes.isEmpty() && !leftOut.isEmpty();
        }
    }

    private static final String START = "(?<![\\p{L}\\p{N}₹.])";
    private static final String END = "(?![\\p{L}\\p{N}])";
    private static final String MONEY = "(₹\\d{1,7}|\\d{2,7})(?:\\.\\d{1,2})?" + END;
    /** Without "under" or "over" beside it, a number has to be a bit longer to be a price. */
    private static final String PLAIN_MONEY = "(₹\\d{1,7}|\\d{3,7})(?:\\.\\d{1,2})?" + END;
    private static final String RUPEES = "(?:rs|inr|rupees?|rupaye|rupay|bucks)";

    private static final Pattern COMMA = Pattern.compile("(?<=\\d),(?=\\d{2,3}(?!\\d))");
    private static final Pattern MANY = Pattern.compile(START
            + "(\\d+(?:\\.\\d+)?)\\s*(k|thousand|hazaa?r|lakhs?|lacs?|hundred|sau)" + END);
    private static final Pattern MARK_BEFORE = Pattern.compile("(?:₹|(?<!\\p{L})" + RUPEES + "(?!\\p{L})\\.?)\\s*(?=\\d)");
    private static final Pattern MARK_AFTER = Pattern.compile("₹?(\\d+(?:\\.\\d+)?)\\s*(?:/-|" + RUPEES + END + "\\.?)");

    private static final Pattern AGE = Pattern.compile(START + "(\\d{1,2})(?:\\s*(?:to|-|–|se)\\s*\\d{1,2})?[\\s-]*"
            + "(years?|yrs?|months?|saal|sal|mahine)(?:[\\s-]*(?:olds?|ke|ki|ka))?" + END + "(?!\\s+(?:warranty|guarantee))");
    private static final Pattern BETWEEN = Pattern.compile(START + "(?:between|from)\\s+" + MONEY + "\\s*(?:and|to|till|aur|se|-|–)\\s*" + MONEY);
    private static final Pattern RANGE = Pattern.compile(START + PLAIN_MONEY + "\\s*(?:to|till|se|-|–)\\s*" + PLAIN_MONEY
            + "(?:\\s+(?:ke beech|tak)" + END + ")?");
    private static final Pattern AROUND = Pattern.compile(START
            + "(?:around|about|approx|approximately|nearly|roughly|near|lagbhag|kareeb|karib)\\s+" + PLAIN_MONEY);
    private static final Pattern UP_TO = Pattern.compile(START + "(?:under|below|beneath|less than|lesser than|lower than|cheaper than"
            + "|not more than|no more than|not over|up ?to|within|max|maximum|at most|budget(?: of| is)?)\\s+" + MONEY);
    private static final Pattern UP_TO_AFTER = Pattern.compile(START + MONEY + "\\s*(?:se kam|se niche|se neeche|ke andar|ke under"
            + "|ke niche|ke neeche|tak|or less|or below|or under|and below|and under|max|maximum|budget)" + END);
    private static final Pattern FROM = Pattern.compile(START
            + "(?:over|above|more than|higher than|at least|min|minimum|starting(?: from| at)?|from)\\s+" + MONEY);
    private static final Pattern FROM_AFTER = Pattern.compile(START + MONEY + "\\s*(?:\\+|(?:se zyada|se jyada|se jada|se upar"
            + "|or more|or above|or over|and above|and over|and up)" + END + ")");
    private static final Pattern RUPEE_NUMBER = Pattern.compile("(₹\\d{1,7})(?:\\.\\d{1,2})?" + END);
    private static final Pattern BARE_NUMBER = Pattern.compile(START + "(\\d{3,6})" + END + "(?!\\.\\d)");

    private static final Pattern SIZE_NAMED = Pattern.compile(START
            + "sizes?\\s*(?:is\\s+|no\\.?\\s*|number\\s+|uk\\s*|:\\s*|-\\s*)?((?:extra |free )?[\\p{L}\\p{N}]+)" + END);
    private static final Pattern NAMED_SIZE = Pattern.compile(START + "((?:extra |free )?[\\p{L}\\p{N}]+)\\s+size" + END);
    private static final Pattern NUMBER_SIZE = Pattern.compile(START + "(?:no\\.?|number|num|uk|us)\\s*(\\d{1,2})" + END);
    private static final Pattern SIZE_NUMBER = Pattern.compile(START + "(\\d{1,2})\\s*(?:no|number|num|uk)" + END);
    private static final Pattern LONE_SIZE = Pattern.compile("x{0,4}[sl]|m|[2-5]xl|\\d{1,2}");
    private static final Pattern MADE_IN = Pattern.compile(START
            + "(?:made|manufactured|produced|mfg)\\s+in\\s+(?:the\\s+)?(\\p{L}+)(\\s+\\p{L}+)?" + END);
    private static final Pattern PAUSE = Pattern.compile("[,;/|!?()&+\"“”]+|\\.(?=\\s|$)");

    private final Vocabulary vocabulary;
    private final boolean exact;
    private final List<Wish> words = new ArrayList<>();
    private final List<Wish> rest = new ArrayList<>();
    private final List<Repair> repairs = new ArrayList<>();
    private final List<String> leftOut = new ArrayList<>();
    private @Nullable BigDecimal least;
    private @Nullable BigDecimal most;

    private Reader(Vocabulary vocabulary, boolean exact) {
        this.vocabulary = vocabulary;
        this.exact = exact;
    }

    /** "exact" means that the words are meant as they are spelled, so nothing is repaired or completed. */
    static Reading read(String sentence, Vocabulary vocabulary, boolean exact) {
        return new Reader(vocabulary, exact).read(sentence);
    }

    private Reading read(String sentence) {
        var text = numbers(Words.plain(sentence));
        text = take(text, AGE, this::age);
        text = prices(text);
        text = sizes(text);
        text = MADE_IN.matcher(text).replaceAll(m -> " , " + Matcher.quoteReplacement(madeIn(m)));
        var parts = PAUSE.split(text);
        for (int part = 0; part < parts.length; part++) {
            phrases(Words.split(parts[part]), part == parts.length - 1);
        }
        var wishes = new ArrayList<>(words);
        wishes.addAll(rest);
        if (least != null || most != null) {
            wishes.add(Wish.price(least, most));
        }
        return new Reading(once(wishes), repairs, leftOut.stream().distinct().toList());
    }

    /** "1,20,000", "2k" and "500/-" become numbers, and a price in rupees carries its sign. */
    private static String numbers(String text) {
        var plain = COMMA.matcher(text).replaceAll("");
        plain = MANY.matcher(plain).replaceAll(m -> {
            var times = switch (m.group(2).charAt(0)) {
                case 'k', 't' -> 1000;
                case 'l' -> 100_000;
                case 's' -> 100;
                default -> m.group(2).equals("hundred") ? 100 : 1000;
            };
            return new BigDecimal(m.group(1)).multiply(BigDecimal.valueOf(times)).setScale(0, RoundingMode.HALF_UP).toPlainString();
        });
        plain = MARK_BEFORE.matcher(plain).replaceAll("₹");
        return MARK_AFTER.matcher(plain).replaceAll("₹$1");
    }

    private boolean age(MatchResult m) {
        boolean child = m.group(2).startsWith("m") || Integer.parseInt(m.group(1)) < 18;
        if (child) {
            rest.add(new Wish(Kind.PERSON, "child", "For a child"));
        }
        return true;
    }

    private String prices(String text) {
        var left = take(text, BETWEEN, m -> price(m.group(1), m.group(2)));
        left = take(left, RANGE, m -> price(m.group(1), m.group(2)));
        left = take(left, AROUND, m -> {
            var middle = amount(m.group(1));
            return price(share(middle, "0.8"), share(middle, "1.2"));
        });
        left = take(left, UP_TO, m -> price(null, m.group(1)));
        left = take(left, UP_TO_AFTER, m -> price(null, m.group(1)));
        left = take(left, FROM_AFTER, m -> price(m.group(1), null));
        left = take(left, FROM, m -> price(m.group(1), null));
        left = take(left, RUPEE_NUMBER, m -> most == null && price(null, m.group(1)));
        return take(left, BARE_NUMBER, m -> most == null && least == null && vocabulary.exact(List.of(m.group(1))) == null
                && price(null, m.group(1)));
    }

    private boolean price(@Nullable String from, @Nullable String to) {
        return price(from == null ? null : amount(from), to == null ? null : amount(to));
    }

    private boolean price(@Nullable BigDecimal from, @Nullable BigDecimal to) {
        boolean swapped = from != null && to != null && from.compareTo(to) > 0;
        least = from == null ? least : swapped ? to : from;
        most = to == null ? most : swapped ? from : to;
        return true;
    }

    private static BigDecimal amount(String written) {
        return new BigDecimal(written.replace("₹", ""));
    }

    private static BigDecimal share(BigDecimal of, String part) {
        return of.multiply(new BigDecimal(part)).setScale(0, RoundingMode.HALF_UP);
    }

    private String sizes(String text) {
        var left = take(text, SIZE_NAMED, this::size);
        left = take(left, NAMED_SIZE, this::size);
        left = take(left, NUMBER_SIZE, this::size);
        return take(left, SIZE_NUMBER, this::size);
    }

    private boolean size(MatchResult m) {
        var size = vocabulary.size(m.group(1));
        size.ifPresent(s -> rest.add(new Wish(Kind.SIZE, s, "Size " + s)));
        return size.isPresent();
    }

    /** The country may have two words. Gives back what does not belong to it. */
    private String madeIn(MatchResult m) {
        var after = m.group(2) == null ? "" : m.group(2);
        for (var name : List.of(m.group(1) + after, m.group(1))) {
            var country = vocabulary.exact(List.of(name));
            if (country != null && country.kind() == Kind.ORIGIN) {
                rest.add(country.wish());
                return name.equals(m.group(1)) ? after : "";
            }
        }
        rest.add(new Wish(Kind.ORIGIN, m.group(1), "Made in " + Words.capital(m.group(1))));
        return after;
    }

    /** Hands every match to "what", and cuts it out when that could use it. */
    private static String take(String text, Pattern pattern, Function<MatchResult, Boolean> what) {
        return pattern.matcher(text).replaceAll(m -> Matcher.quoteReplacement(what.apply(m) ? " , " : m.group()));
    }

    private void phrases(List<String> tokens, boolean end) {
        int at = 0;
        while (at < tokens.size()) {
            at += next(tokens, at, end);
        }
    }

    /** Understands the words from here on, and says how many of them it has used. */
    private int next(List<String> tokens, int at, boolean end) {
        for (int n = Math.min(Vocabulary.LONGEST, tokens.size() - at); n > 1; n--) {
            if (known(vocabulary.exact(tokens.subList(at, at + n)))) {
                return n;
            }
        }
        var word = tokens.get(at);
        var one = vocabulary.exact(List.of(word));
        if (!exact && at + 1 < tokens.size() && joined(word, tokens.get(at + 1), one)) {
            return 2;
        }
        if (known(one) || lone(word, at) || known(vocabulary.described(word))) {
            return 1;
        }
        boolean last = end && at == tokens.size() - 1;
        if (exact || !guessed(word, last)) {
            leftOut.add(word);
        }
        return 1;
    }

    /** "back pack", when at least one half alone means nothing. */
    private boolean joined(String word, String after, @Nullable Entry one) {
        var both = vocabulary.exact(List.of(word + after));
        if (both == null || both.kind() == Kind.SKIP || one != null && vocabulary.exact(List.of(after)) != null) {
            return false;
        }
        words.add(both.wish());
        repairs.add(new Repair(word + " " + after, both.written()));
        return true;
    }

    /** "kurta xl" or "shoes 8". A number in front is more likely a number of things. */
    private boolean lone(String word, int at) {
        var size = LONE_SIZE.matcher(word).matches() && (at > 0 || !Character.isDigit(word.charAt(0)))
                ? vocabulary.size(word).orElse("") : "";
        if (size.isEmpty()) {
            return false;
        }
        rest.add(new Wish(Kind.SIZE, size, "Size " + size));
        return true;
    }

    private boolean guessed(String word, boolean last) {
        var begun = vocabulary.begun(word, last);
        if (begun != null) {
            words.add(begun.wish());
            if (!last) {
                repairs.add(new Repair(word, begun.written()));
            }
            return true;
        }
        var two = vocabulary.split(word);
        if (two != null) {
            two.forEach(e -> words.add(e.wish()));
            repairs.add(new Repair(word, two.getFirst().written() + " " + two.getLast().written()));
            return true;
        }
        var near = vocabulary.nearest(word);
        if (near == null || near.kind() == Kind.SKIP) {
            return false;
        }
        words.add(near.wish());
        repairs.add(new Repair(word, near.written()));
        return true;
    }

    private boolean known(@Nullable Entry entry) {
        if (entry != null && entry.kind() != Kind.SKIP) {
            words.add(entry.wish());
        }
        return entry != null;
    }

    private static List<Wish> once(List<Wish> wishes) {
        var keys = new ArrayList<String>();
        return wishes.stream().filter(w -> !keys.contains(w.key()) && keys.add(w.key())).toList();
    }
}
