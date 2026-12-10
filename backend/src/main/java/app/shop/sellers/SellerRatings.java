package app.shop.sellers;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How buyers rate another seller, as the e-commerce rules ask the shop to show any rating of a seller. An account rates
 * a seller once something it ordered from them was delivered: 1 to 5 stars, one rating for each seller, which it may
 * change or take back at any time. Its orders are also those its phone confirmed as a guest since it signed in, as for
 * the reviews. Shoppers see how many rated a seller and the average, never who. The shop's own row is not rated: its
 * products have their reviews.
 */
@Service
public class SellerRatings {

    static final String NOT_YET = "You can rate a seller once something you ordered from them was delivered to you.";
    static final String STARS = "Please choose from 1 to 5 stars.";

    /** Delivered orders of the account, and of its phone as a guest since it signed in, as for the reviews. */
    private static final String DELIVERED = """
            from orders o
            join order_item i on i.order_id = o.id
            join product_variant v on v.id = i.variant_id
            join product p on p.id = v.product_id
            where (o.customer_id = :customer or o.customer_id is null and o.phone = :phone
                   and o.confirmed_at is not null and o.hidden_at is null)
              and o.status = 'delivered' and p.seller_id <> (select min(id) from seller)
            """;

    /** How many rated a seller, and their average stars, to one decimal; 0 and 0 when nobody did. */
    public record Rating(int ratings, double average) {}

    /**
     * A seller the account bought from and received, with the name shoppers see, the day of the latest delivered order
     * with something of theirs, and the account's stars, when it rated them.
     */
    public record ToRate(long seller, String name, Instant ordered, @Nullable Integer stars) {}

    /** A rating, as the file of everything kept about the shopper shows it. */
    public record KeptRating(String seller, int stars, Instant ratedAt, Instant changedAt) {}

    private final JdbcClient jdbc;
    private final Clock clock;

    SellerRatings(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The sellers the account received something from, the latest order first: 20 at most. */
    public List<ToRate> toRate(long customer, String phone) {
        return sellers(customer, phone, null);
    }

    /** The sellers the account received something from, or only the one given, however long ago. */
    private List<ToRate> sellers(long customer, String phone, @Nullable Long one) {
        return jdbc.sql("""
                select s.id, s.name, d.ordered, r.stars
                from (select p.seller_id, max(o.placed_at) as ordered
                """ + DELIVERED + """
                      group by p.seller_id) d
                join seller s on s.id = d.seller_id
                left join seller_rating r on r.seller_id = s.id and r.customer_id = :customer
                where cast(:one as bigint) is null or s.id = :one
                order by d.ordered desc, s.id
                limit 20
                """)
                .param("customer", customer)
                .param("phone", phone)
                .param("one", one, Types.BIGINT)
                .query((rs, n) -> new ToRate(rs.getLong("id"), rs.getString("name"),
                        rs.getObject("ordered", OffsetDateTime.class).toInstant(), (Integer) rs.getObject("stars")))
                .list();
    }

    /**
     * Rates the seller, or changes the rating. Only an account that received something it ordered from them rates
     * them; the same stars again change nothing.
     */
    @Transactional
    public ToRate rate(long customer, String phone, long seller, @Nullable Integer stars) {
        if (stars == null || stars < 1 || stars > 5) {
            throw new Refused("stars", STARS);
        }
        var bought = jdbc.sql("select exists (select 1 " + DELIVERED + " and p.seller_id = :seller)")
                .param("customer", customer)
                .param("phone", phone)
                .param("seller", seller)
                .query(Boolean.class).single();
        if (!bought) {
            throw new Refused("stars", NOT_YET);
        }
        var now = clock.instant();
        jdbc.sql("""
                insert into seller_rating (seller_id, customer_id, stars, rated_at, changed_at)
                values (:seller, :customer, :stars, :now, :now)
                on conflict (seller_id, customer_id) do update set stars = excluded.stars,
                  changed_at = excluded.changed_at
                where seller_rating.stars <> excluded.stars
                """)
                .param("seller", seller)
                .param("customer", customer)
                .param("stars", stars)
                .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .update();
        // that one seller, also when the account received things from more than 20
        return sellers(customer, phone, seller).stream().findFirst()
                .orElseThrow(() -> new NotFound("There is no such seller on the shop."));
    }

    /** Takes the rating back. Pressed twice, it is taken back once. */
    public void remove(long customer, long seller) {
        jdbc.sql("delete from seller_rating where seller_id = :seller and customer_id = :customer")
                .param("seller", seller)
                .param("customer", customer)
                .update();
    }

    /** How many rated the seller, and their average stars. */
    public Rating of(long seller) {
        return jdbc.sql("""
                select count(*) as ratings, coalesce(round(avg(stars), 1), 0) as average
                from seller_rating where seller_id = :seller
                """)
                .param("seller", seller)
                .query((rs, n) -> new Rating(rs.getInt("ratings"), rs.getDouble("average")))
                .single();
    }

    /** The ratings of the account, the latest change first, for the file of everything kept about them. */
    public List<KeptRating> everyOf(long customer) {
        return jdbc.sql("""
                select s.name, r.stars, r.rated_at, r.changed_at
                from seller_rating r join seller s on s.id = r.seller_id
                where r.customer_id = :customer
                order by r.changed_at desc, r.seller_id
                """)
                .param("customer", customer)
                .query((rs, n) -> new KeptRating(rs.getString("name"), rs.getInt("stars"),
                        rs.getObject("rated_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("changed_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    /** The stars of the account for the seller, when it rated them. */
    public Optional<Integer> mine(long customer, long seller) {
        return jdbc.sql("select stars from seller_rating where seller_id = :seller and customer_id = :customer")
                .param("seller", seller)
                .param("customer", customer)
                .query(Integer.class)
                .optional();
    }
}
