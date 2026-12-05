package app.shop.reviews;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import app.shop.media.MediaStore;
import app.shop.media.Photo;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviews from real buyers. A signed-in shopper whose order with a product was delivered writes one review of it: 1 to
 * 5 stars, a title and words if they like, the name shown above it, and up to 4 photos. Every new or changed review
 * waits until a person of the shop looked at it, and only then shows. The shop does not show a review only for one of
 * the reasons it publishes ({@link HideReason}); it never changes the words, and shows bad reviews as well as good
 * ones.
 */
@Service
public class Reviews {

    public static final int MOST_PHOTOS = 4;
    public static final int PAGE = 10;
    public static final int LONGEST_TITLE = 80;
    public static final int LONGEST_WORDS = 2000;
    public static final int LONGEST_NAME = 40;
    /** The longest side of a photo of a review, in pixels: the shopper's browser makes a larger photo smaller first. */
    public static final int PHOTO_SIDE = 2560;
    /** How many photos an account may add in an hour: 4 for each of 3 reviews. */
    public static final int PHOTOS_AN_HOUR = 12;

    /** Waiting for a person of the shop, shown to everybody, or not shown for a reason the shopper is told. */
    public enum ReviewState {
        WAITING, SHOWN, HIDDEN
    }

    /** The only reasons not to show a review, as the shop publishes them. A low rating is never one. */
    public enum HideReason {
        OFF_TOPIC("off-topic", "It is not about the product or how it was delivered."),
        RUDE("rude", "It is rude, hateful or threatening."),
        PERSONAL("personal", "It shows personal details, such as a phone number, an address or an email."),
        ADVERT("advert", "It advertises something, or sends people to another website."),
        NOT_OWN("not-own", "The words or the photos are not the shopper's own."),
        UNLAWFUL("unlawful", "It is against the law.");

        private final String code;
        private final String words;

        HideReason(String code, String words) {
            this.code = code;
            this.words = words;
        }

        /** The reason in a sentence, as the shopper and the staff read it. */
        public String words() {
            return words;
        }

        static HideReason of(String code) {
            for (var reason : values()) {
                if (reason.code.equals(code)) {
                    return reason;
                }
            }
            throw new IllegalStateException("No reason " + code);
        }
    }

    /** What an account bought of a product and received: its colour and size, and the name the order was for. */
    public record Bought(long variant, String colour, String size, String name) {

        /** "Asha K." for "Asha Kumari": the name above a new review, until the shopper writes another. */
        public String shownName() {
            var parts = name.strip().split("\\s+");
            var first = parts[0];
            var shown = parts.length > 1 ? first + " " + parts[parts.length - 1].codePoints().limit(1)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append) + "." : first;
            return shown.length() > LONGEST_NAME ? shown.substring(0, LONGEST_NAME).strip() : shown;
        }
    }

    /** A review as everybody sees it: "at" is when it was written last; "answer" is the shop's, or empty. */
    public record Review(long id, int stars, String title, String words, String name, String colour, String size,
            Instant at, List<Photo> photos, String answer, @Nullable Instant answeredAt) {}

    /** How many shown reviews gave so many stars. */
    public record Count(int stars, int reviews) {}

    /** The shown reviews of a product in numbers: how many, their average stars, and how many of each, 5 first. */
    public record Summary(int reviews, double average, List<Count> counts) {}

    /** A page of the shown reviews of a product, newest first, maybe only those with so many stars. */
    public record Shown(Summary summary, List<Review> reviews, int page, int pages) {}

    /** A review as its shopper sees it, also while it waits or is not shown; "reason" says why not. */
    public record Mine(long id, long product, int stars, String title, String words, String name, String colour,
            String size, ReviewState state, @Nullable HideReason reason, Instant writtenAt, Instant changedAt,
            List<Photo> photos, String answer, @Nullable Instant answeredAt) {}

    /**
     * A review as the staff check it. "version" goes up with every change of the shopper: showing or not showing is
     * of the version that was read, so a change in the moment between is not shown unread.
     */
    public record Checked(long id, long product, int version, int stars, String title, String words, String name,
            String colour, String size, ReviewState state, @Nullable HideReason reason, Instant writtenAt,
            Instant changedAt, @Nullable String checkedBy, @Nullable Instant checkedAt, String answer,
            @Nullable String answeredBy, @Nullable Instant answeredAt, List<Photo> photos) {}

    /** A page of the reviews in one state, and how many wait of all. */
    public record Listed(List<Checked> reviews, int total, int waiting) {}

    /** A review as the shop keeps it, for the copy of a shopper's data. */
    public record KeptReview(String product, int stars, String title, String words, String name, ReviewState state,
            @Nullable HideReason reason, Instant writtenAt, Instant changedAt, int photos, String answer) {}

    private final JdbcClient jdbc;
    private final MediaStore media;
    private final Clock clock;

    /** The photos each account added in this hour, held in memory: a new hour starts from nothing. */
    private final Map<Long, Integer> added = new HashMap<>();
    private long hour = Long.MIN_VALUE;

    Reviews(JdbcClient jdbc, MediaStore media, Clock clock) {
        this.jdbc = jdbc;
        this.media = media;
        this.clock = clock;
    }

    // ---- for everybody

    /** The shown reviews of a product, newest first, a page at a time; "stars" 1 to 5 shows only those. */
    public Shown shown(long product, @Nullable Integer stars, int page) {
        var summary = summary(product);
        int total = stars == null ? summary.reviews()
                : summary.counts().stream().filter(c -> c.stars() == stars).mapToInt(Count::reviews).sum();
        int pages = Math.max(1, (total + PAGE - 1) / PAGE);
        int at = Math.clamp(page, 1, pages);
        record Row(long id, int stars, String title, String words, String name, String colour, String size,
                Instant at, String answer, @Nullable Instant answeredAt) {}
        var rows = jdbc.sql("""
                select r.id, r.stars, r.title, r.words, r.shown_name, r.changed_at, r.answer, r.answered_at,
                       coalesce(v.colour, '') as colour, coalesce(v.size, '') as size
                from review r
                left join product_variant v on v.id = r.variant_id
                where r.product_id = :product and r.state = 'shown' and (:stars = 0 or r.stars = :stars)
                order by r.changed_at desc, r.id desc
                limit :limit offset :offset
                """)
                .param("product", product)
                .param("stars", stars == null ? 0 : stars)
                .param("limit", PAGE)
                .param("offset", (at - 1) * PAGE)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getInt("stars"), rs.getString("title"),
                        rs.getString("words"), rs.getString("shown_name"), rs.getString("colour"),
                        rs.getString("size"), instant(rs, "changed_at"), rs.getString("answer"),
                        nullableInstant(rs, "answered_at")))
                .list();
        var photos = photosOf(rows.stream().map(Row::id).toList());
        var reviews = rows.stream().map(r -> new Review(r.id(), r.stars(), r.title(), r.words(), r.name(), r.colour(),
                r.size(), r.at(), photos.getOrDefault(r.id(), List.of()), r.answer(), r.answeredAt())).toList();
        return new Shown(summary, reviews, at, pages);
    }

    /** The shown reviews of a product in numbers. */
    public Summary summary(long product) {
        var each = new HashMap<Integer, Integer>();
        jdbc.sql("""
                select stars, count(*) as n from review where product_id = :product and state = 'shown' group by stars
                """)
                .param("product", product)
                .query(rs -> {
                    each.put(rs.getInt("stars"), rs.getInt("n"));
                });
        int reviews = 0;
        int sum = 0;
        var counts = new ArrayList<Count>();
        for (int stars = 5; stars >= 1; stars--) {
            int n = each.getOrDefault(stars, 0);
            counts.add(new Count(stars, n));
            reviews += n;
            sum += n * stars;
        }
        double average = reviews == 0 ? 0 : Math.round(10.0 * sum / reviews) / 10.0;
        return new Summary(reviews, average, counts);
    }

    // ---- for the shopper

    /**
     * What the account bought of the product and received, the latest first; nothing when it did not. Its orders are
     * also those its phone confirmed as a guest since it signed in, as on the page of its orders.
     */
    public Optional<Bought> bought(long customer, String phone, long product) {
        return jdbc.sql("""
                select i.variant_id, i.colour, i.size, o.name
                from orders o
                join order_item i on i.order_id = o.id
                join product_variant v on v.id = i.variant_id
                where (o.customer_id = :customer or o.customer_id is null and o.phone = :phone
                       and o.confirmed_at is not null and o.hidden_at is null)
                  and o.status = 'delivered' and v.product_id = :product
                order by o.placed_at desc, o.id desc, i.position
                limit 1
                """)
                .param("customer", customer)
                .param("phone", phone)
                .param("product", product)
                .query((rs, n) -> new Bought(rs.getLong("variant_id"), rs.getString("colour"), rs.getString("size"),
                        rs.getString("name")))
                .optional();
    }

    /** The products the account received and has not reviewed yet, the latest first: 20 at most. */
    public List<Long> toReview(long customer, String phone) {
        return jdbc.sql("""
                select v.product_id
                from orders o
                join order_item i on i.order_id = o.id
                join product_variant v on v.id = i.variant_id
                where (o.customer_id = :customer or o.customer_id is null and o.phone = :phone
                       and o.confirmed_at is not null and o.hidden_at is null)
                  and o.status = 'delivered'
                  and not exists (select 1 from review r
                                  where r.customer_id = :customer and r.product_id = v.product_id)
                group by v.product_id
                order by max(o.placed_at) desc, v.product_id
                limit 20
                """)
                .param("customer", customer)
                .param("phone", phone)
                .query(Long.class)
                .list();
    }

    /** The review of the account of a product, in whatever state it is. */
    public Optional<Mine> mine(long customer, long product) {
        return mineWhere("r.customer_id = :customer and r.product_id = :product", customer, product).stream()
                .findFirst();
    }

    /** Every review of the account, the latest change first. */
    public List<Mine> allMine(long customer) {
        return mineWhere("r.customer_id = :customer", customer, 0);
    }

    /**
     * Writes the review of a product, or changes it. Either way it waits for a person of the shop again, unless
     * nothing changed. Only an account that received the product writes about it.
     */
    @Transactional
    public Mine write(long customer, String phone, long product, @Nullable Integer stars, @Nullable String title,
            @Nullable String words, @Nullable String name) {
        var bought = bought(customer, phone, product).orElseThrow(() -> new Refused("product",
                "You can review a product once it was delivered to you."));
        if (stars == null || stars < 1 || stars > 5) {
            throw new Refused("stars", "Please choose 1 to 5 stars.");
        }
        var line = oneLine(title);
        if (line.length() > LONGEST_TITLE) {
            throw new Refused("title", "A title has at most " + LONGEST_TITLE + " letters.");
        }
        var text = text(words);
        if (text.length() > LONGEST_WORDS) {
            throw new Refused("words", "A review has at most " + LONGEST_WORDS + " letters.");
        }
        var shown = oneLine(name);
        if (shown.isEmpty()) {
            throw new Refused("name", "Please write the name to show above your review: a first name is enough.");
        }
        if (shown.length() > LONGEST_NAME) {
            throw new Refused("name", "A name has at most " + LONGEST_NAME + " letters.");
        }
        jdbc.sql("""
                insert into review (product_id, customer_id, variant_id, stars, title, words, shown_name)
                values (:product, :customer, :variant, :stars, :title, :words, :name)
                on conflict (customer_id, product_id) do update set
                  variant_id = excluded.variant_id, stars = excluded.stars, title = excluded.title,
                  words = excluded.words, shown_name = excluded.shown_name, changed_at = now(),
                  version = review.version + 1, state = 'waiting', reason = null, checked_by = null, checked_at = null
                where (review.stars, review.title, review.words, review.shown_name)
                  is distinct from (excluded.stars, excluded.title, excluded.words, excluded.shown_name)
                """)
                .param("product", product)
                .param("customer", customer)
                .param("variant", bought.variant())
                .param("stars", stars)
                .param("title", line)
                .param("words", text)
                .param("name", shown)
                .update();
        return mine(customer, product).orElseThrow();
    }

    /** Deletes the review of the account of a product, with its photos. Pressed twice, it is deleted once. */
    @Transactional
    public void delete(long customer, long product) {
        jdbc.sql("delete from review where customer_id = :customer and product_id = :product")
                .param("customer", customer)
                .param("product", product)
                .update();
    }

    /** Adds a photo to the review, which then waits for a person of the shop again. 4 at most. */
    @Transactional
    public Mine addPhoto(long customer, long product, byte[] file) {
        long review = jdbc.sql("""
                select id from review where customer_id = :customer and product_id = :product for update
                """)
                .param("customer", customer)
                .param("product", product)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new Refused("review", "Please send your review first, then add photos to it."));
        int has = jdbc.sql("select count(*) from review_photo where review_id = :review")
                .param("review", review)
                .query(Integer.class)
                .single();
        if (has >= MOST_PHOTOS) {
            throw new Refused("file", "A review has at most " + MOST_PHOTOS + " photos.");
        }
        if (!mayAddPhoto(customer)) {
            throw new Refused("file", "You added " + PHOTOS_AN_HOUR + " photos in this hour. Please add more later.");
        }
        var photo = media.addPhoto(file, PHOTO_SIDE);
        jdbc.sql("insert into review_photo (review_id, media_id) values (:review, :media)")
                .param("review", review)
                .param("media", photo.id())
                .update();
        jdbc.sql("""
                update review set changed_at = now(), version = version + 1, state = 'waiting', reason = null,
                  checked_by = null, checked_at = null
                where id = :review
                """)
                .param("review", review)
                .update();
        return mine(customer, product).orElseThrow();
    }

    /** Takes a photo away from the review; it is deleted within the hour. Pressed twice, it is taken once. */
    @Transactional
    public Mine removePhoto(long customer, long product, UUID photo) {
        int gone = jdbc.sql("""
                delete from review_photo p using review r
                where p.review_id = r.id and r.customer_id = :customer and r.product_id = :product
                  and p.media_id = :media
                """)
                .param("customer", customer)
                .param("product", product)
                .param("media", photo)
                .update();
        if (gone > 0) {
            // what shows changed: the staff see it as a new version, though nothing new has to be checked
            jdbc.sql("update review set version = version + 1 where customer_id = :customer and product_id = :product")
                    .param("customer", customer)
                    .param("product", product)
                    .update();
        }
        return mine(customer, product)
                .orElseThrow(() -> new Refused("review", "There is no review of yours of this product."));
    }

    /** Every review of the account as the shop keeps it, oldest first: for the copy of their data. */
    public List<KeptReview> everyOf(long customer) {
        return jdbc.sql("""
                select p.name as product, r.stars, r.title, r.words, r.shown_name, r.state, r.reason, r.written_at,
                       r.changed_at, r.answer, (select count(*) from review_photo f where f.review_id = r.id) as photos
                from review r
                join product p on p.id = r.product_id
                where r.customer_id = :customer
                order by r.written_at, r.id
                """)
                .param("customer", customer)
                .query((rs, n) -> new KeptReview(rs.getString("product"), rs.getInt("stars"), rs.getString("title"),
                        rs.getString("words"), rs.getString("shown_name"), state(rs), reason(rs),
                        instant(rs, "written_at"), instant(rs, "changed_at"), rs.getInt("photos"),
                        rs.getString("answer")))
                .list();
    }

    // ---- for the staff

    /** The reviews in one state: those waiting the longest first, the others the latest checked first. */
    public Listed listed(ReviewState state, int offset, int limit) {
        var where = "r.state = :state";
        var order = state == ReviewState.WAITING ? "r.changed_at, r.id" : "r.checked_at desc, r.id desc";
        var reviews = checkedWhere(where + " order by " + order + " limit :limit offset :offset", state, 0, offset,
                limit);
        int total = jdbc.sql("select count(*) from review where state = :state")
                .param("state", code(state))
                .query(Integer.class)
                .single();
        int waiting = jdbc.sql("select count(*) from review where state = 'waiting'").query(Integer.class).single();
        return new Listed(reviews, total, waiting);
    }

    /** One review, for the staff. */
    public Optional<Checked> one(long id) {
        return checkedWhere("r.id = :id", ReviewState.WAITING, id, 0, 1).stream().findFirst();
    }

    /** Shows the version of the review that the person read. */
    @Transactional
    public Checked show(long id, int version, long staff) {
        return check(id, version, staff, ReviewState.SHOWN, null);
    }

    /** Does not show the version of the review that the person read, for a reason the shopper is told. */
    @Transactional
    public Checked hide(long id, int version, long staff, HideReason reason) {
        return check(id, version, staff, ReviewState.HIDDEN, reason);
    }

    /** The shop's answer under the review, or with empty words none. The answer shows with the review. */
    @Transactional
    public Checked answer(long id, long staff, @Nullable String words) {
        var text = text(words);
        if (text.length() > LONGEST_WORDS) {
            throw new Refused("words", "An answer has at most " + LONGEST_WORDS + " letters.");
        }
        int changed = jdbc.sql("""
                update review set answer = :words,
                  answered_by = case when :words = '' then null else :staff end,
                  answered_at = case when :words = '' then null else now() end
                where id = :id
                """)
                .param("id", id)
                .param("words", text)
                .param("staff", staff)
                .update();
        if (changed == 0) {
            throw new Refused("review", "There is no such review.");
        }
        return one(id).orElseThrow();
    }

    /** Deletes the photos nobody uses any more, files and all. Once an hour; the tests when they choose to. */
    public int tidy() {
        var unused = jdbc.sql("select media_id from media_unused order by since limit 500").query(UUID.class).list();
        if (unused.isEmpty()) {
            return 0;
        }
        media.forget(unused);
        jdbc.sql("delete from media_unused where media_id in (:ids)").param("ids", unused).update();
        return unused.size();
    }

    // ----

    /** Whether the account may add one more photo in this hour; one it may is counted. */
    private boolean mayAddPhoto(long customer) {
        long now = clock.instant().getEpochSecond() / 3600;
        synchronized (added) {
            if (now != hour) {
                hour = now;
                added.clear();
            }
            if (added.getOrDefault(customer, 0) >= PHOTOS_AN_HOUR) {
                return false;
            }
            added.merge(customer, 1, Integer::sum);
            return true;
        }
    }

    private Checked check(long id, int version, long staff, ReviewState state, @Nullable HideReason reason) {
        int changed = jdbc.sql("""
                update review set state = :state, reason = :reason, checked_by = :staff, checked_at = now()
                where id = :id and version = :version
                """)
                .param("id", id)
                .param("version", version)
                .param("state", code(state))
                .param("reason", reason == null ? null : reason.code)
                .param("staff", staff)
                .update();
        if (changed == 0) {
            if (one(id).isEmpty()) {
                throw new Refused("review", "There is no such review: its shopper may have deleted it.");
            }
            throw new Refused("version", "The shopper changed this review a moment ago. Please read it again.");
        }
        return one(id).orElseThrow();
    }

    private List<Mine> mineWhere(String where, long customer, long product) {
        record Row(long id, long product, int stars, String title, String words, String name, String colour,
                String size, ReviewState state, @Nullable HideReason reason, Instant writtenAt, Instant changedAt,
                String answer, @Nullable Instant answeredAt) {}
        var rows = jdbc.sql("""
                select r.*, coalesce(v.colour, '') as colour, coalesce(v.size, '') as size
                from review r
                left join product_variant v on v.id = r.variant_id
                where %s
                order by r.changed_at desc, r.id desc
                """.formatted(where))
                .param("customer", customer)
                .param("product", product)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getLong("product_id"), rs.getInt("stars"),
                        rs.getString("title"), rs.getString("words"), rs.getString("shown_name"),
                        rs.getString("colour"), rs.getString("size"), state(rs), reason(rs),
                        instant(rs, "written_at"), instant(rs, "changed_at"), rs.getString("answer"),
                        nullableInstant(rs, "answered_at")))
                .list();
        var photos = photosOf(rows.stream().map(Row::id).toList());
        return rows.stream().map(r -> new Mine(r.id(), r.product(), r.stars(), r.title(), r.words(), r.name(),
                r.colour(), r.size(), r.state(), r.reason(), r.writtenAt(), r.changedAt(),
                photos.getOrDefault(r.id(), List.of()), r.answer(), r.answeredAt())).toList();
    }

    private List<Checked> checkedWhere(String where, ReviewState state, long id, int offset, int limit) {
        record Row(long id, long product, int version, int stars, String title, String words, String name,
                String colour, String size, ReviewState state, @Nullable HideReason reason, Instant writtenAt,
                Instant changedAt, @Nullable String checkedBy, @Nullable Instant checkedAt, String answer,
                @Nullable String answeredBy, @Nullable Instant answeredAt) {}
        var rows = jdbc.sql("""
                select r.*, coalesce(v.colour, '') as colour, coalesce(v.size, '') as size,
                       c.name as checked_by_name, a.name as answered_by_name
                from review r
                left join product_variant v on v.id = r.variant_id
                left join staff c on c.id = r.checked_by
                left join staff a on a.id = r.answered_by
                where %s
                """.formatted(where))
                .param("state", code(state))
                .param("id", id)
                .param("offset", offset)
                .param("limit", limit)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getLong("product_id"), rs.getInt("version"),
                        rs.getInt("stars"), rs.getString("title"), rs.getString("words"), rs.getString("shown_name"),
                        rs.getString("colour"), rs.getString("size"), state(rs), reason(rs),
                        instant(rs, "written_at"), instant(rs, "changed_at"), rs.getString("checked_by_name"),
                        nullableInstant(rs, "checked_at"), rs.getString("answer"), rs.getString("answered_by_name"),
                        nullableInstant(rs, "answered_at")))
                .list();
        var photos = photosOf(rows.stream().map(Row::id).toList());
        return rows.stream().map(r -> new Checked(r.id(), r.product(), r.version(), r.stars(), r.title(), r.words(),
                r.name(), r.colour(), r.size(), r.state(), r.reason(), r.writtenAt(), r.changedAt(), r.checkedBy(),
                r.checkedAt(), r.answer(), r.answeredBy(), r.answeredAt(), photos.getOrDefault(r.id(), List.of())))
                .toList();
    }

    /** The photos of these reviews, in the order they were added. */
    private Map<Long, List<Photo>> photosOf(List<Long> reviews) {
        if (reviews.isEmpty()) {
            return Map.of();
        }
        var ids = new LinkedHashMap<UUID, Long>();
        jdbc.sql("select review_id, media_id from review_photo where review_id in (:reviews) order by id")
                .param("reviews", reviews)
                .query(rs -> {
                    ids.put(rs.getObject("media_id", UUID.class), rs.getLong("review_id"));
                });
        var found = media.photos(ids.keySet());
        var photos = new HashMap<Long, List<Photo>>();
        ids.forEach((media, review) -> {
            var photo = found.get(media);
            if (photo != null) {
                photos.computeIfAbsent(review, r -> new ArrayList<>()).add(photo);
            }
        });
        return photos;
    }

    /**
     * One line: no line breaks, no runs of spaces, no control letters, and none of the marks that turn the direction
     * of the words around. The joiners that Indian scripts and emoji need stay.
     */
    private static String oneLine(@Nullable String words) {
        return words == null ? "" : words.replaceAll("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069\\s]+", " ").strip();
    }

    /** Lines kept, at most one empty line between two, and within a line as {@link #oneLine} has it. */
    private static String text(@Nullable String words) {
        if (words == null) {
            return "";
        }
        var lines = words.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069&&[^\\n]]", " ")
                .lines().map(l -> l.replaceAll("[ \\t\\u00a0]+", " ").strip()).toList();
        return String.join("\n", lines).replaceAll("\\n{3,}", "\n\n").strip();
    }

    private static String code(ReviewState state) {
        return state.name().toLowerCase(java.util.Locale.ROOT);
    }

    private static ReviewState state(ResultSet rs) throws SQLException {
        return ReviewState.valueOf(rs.getString("state").toUpperCase(java.util.Locale.ROOT));
    }

    private static @Nullable HideReason reason(ResultSet rs) throws SQLException {
        var code = rs.getString("reason");
        return code == null ? null : HideReason.of(code);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getTimestamp(column).toInstant();
    }

    private static @Nullable Instant nullableInstant(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
