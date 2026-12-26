package app.shop.catalogue;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import app.shop.catalogue.Product.Label;
import app.shop.catalogue.Product.Photo;
import app.shop.catalogue.Product.State;
import app.shop.catalogue.Product.Tag;
import app.shop.catalogue.Product.Tax;
import app.shop.catalogue.Product.Variant;
import app.shop.catalogue.Product.Video;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Reads products. A list of products is always read with a handful of questions, however long it is. */
@Service
public class Catalogue {

    /**
     * Whether the seller "s" may sell now: it was never stopped, and it is the shop itself (the first row of seller), or
     * the owner has set the commission and the seller has written how shoppers reach them (seller_contact). The same
     * rule as Sellers.sells, read with the products, so a seller who is stopped, or a commission taken away, takes their
     * products off sale at once, also in carts and wishlists.
     */
    static final String SELLS = """
            (s.stopped_at is null and (s.id = (select min(id) from seller) or (exists (
              select 1 from shop_setting k where k.key = 'marketplace.commission' and btrim(k.value) <> '')
              and exists (select 1 from seller_contact sc where sc.seller_id = s.id))))""";

    /** Whether the product "p" of the seller "s" is on sale: put on sale, and its seller sells. */
    static final String ON_SALE = "(p.state = 'live' and " + SELLS + ")";

    private static final String PRODUCT = """
            select p.*, c.slug as category_slug, c.name as category_name, %s as sells
            from product p join category c on c.id = p.category_id join seller s on s.id = p.seller_id
            """.formatted(SELLS);

    private final JdbcClient jdbc;

    Catalogue(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** All departments, in the order of the shop. */
    public List<Category> categories() {
        return jdbc.sql("select id, slug, name from category order by position, id").query(Category.class).list();
    }

    /** The departments that have something to sell. */
    public List<Category> departments() {
        return jdbc.sql("""
                select id, slug, name from category c
                where exists (select 1 from product p join seller s on s.id = p.seller_id
                              where p.category_id = c.id and %s)
                order by position, id
                """.formatted(ON_SALE)).query(Category.class).list();
    }

    public Optional<Category> category(String slug) {
        return jdbc.sql("select id, slug, name from category where slug = :slug").param("slug", slug)
                .query(Category.class).optional();
    }

    /** Products on sale, of one department or of all. */
    public List<Product> live(@Nullable String category, int from, int most) {
        var sql = PRODUCT + "where " + ON_SALE + (category == null ? "" : " and c.slug = :category")
                + " order by p.position, p.id limit :most offset :from";
        var query = jdbc.sql(sql).param("most", most).param("from", from);
        if (category != null) {
            query = query.param("category", category);
        }
        return whole(query.query(Catalogue::row).list());
    }

    public Optional<Product> live(String slug) {
        return whole(jdbc.sql(PRODUCT + "where p.slug = :slug and " + ON_SALE).param("slug", slug)
                .query(Catalogue::row).list()).stream().findFirst();
    }

    /** The product with this web name, whatever its state: a shopper may have kept one that is not sold any more. */
    public Optional<Product> withSlug(String slug) {
        return whole(jdbc.sql(PRODUCT + "where p.slug = :slug").param("slug", slug).query(Catalogue::row).list())
                .stream().findFirst();
    }

    /** Every product on sale that has a video, in the order of the shop. */
    public List<Long> filmed() {
        return jdbc.sql("""
                select p.id from product p join seller s on s.id = p.seller_id
                where %s and exists (select 1 from product_video v where v.product_id = p.id)
                order by p.position, p.id
                """.formatted(ON_SALE)).query(Long.class).list();
    }

    public Optional<Product> product(long id) {
        return products(List.of(id)).stream().findFirst();
    }

    /** These products in this order, whatever their state. */
    public List<Product> products(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        var found = new HashMap<Long, Product>();
        whole(jdbc.sql(PRODUCT + "where p.id in (:ids)").param("ids", ids).query(Catalogue::row).list())
                .forEach(p -> found.put(p.id(), p));
        return ids.stream().map(found::get).filter(Objects::nonNull).toList();
    }

    /** The products these variants belong to. */
    public Collection<Long> productsOf(Collection<Long> variants) {
        return variants.isEmpty() ? List.of() : jdbc
                .sql("select distinct product_id from product_variant where id in (:ids)").param("ids", variants)
                .query(Long.class).list();
    }

    public boolean empty() {
        return jdbc.sql("select not exists (select 1 from product)").query(Boolean.class).single();
    }

    /** How many products a department has, and how many of them are on sale. */
    public record Count(int products, int live) {}

    /**
     * Every product, also drafts and stopped ones, in the order of the shop. The words are looked for in the name, the
     * web address and the SKUs; empty words find everything. "seller" keeps the products of one row of seller.
     */
    public List<Product> all(String words, @Nullable State state, @Nullable Long category, @Nullable Long seller) {
        var like = "%" + words.strip().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                + "%";
        return whole(jdbc.sql(PRODUCT + """
                where (cast(:state as text) is null or p.state = :state)
                  and (cast(:category as bigint) is null or p.category_id = :category)
                  and (cast(:seller as bigint) is null or p.seller_id = :seller)
                  and (lower(p.name) like :like or p.slug like :like
                       or exists (select 1 from product_variant v where v.product_id = p.id and lower(v.sku) like :like))
                order by p.position, p.id
                """)
                .param("state", state == null ? null : state.name().toLowerCase(Locale.ROOT), java.sql.Types.VARCHAR)
                .param("category", category, java.sql.Types.BIGINT).param("seller", seller, java.sql.Types.BIGINT)
                .param("like", like)
                .query(Catalogue::row).list());
    }

    /** Per department id. A department without products is left out. */
    public Map<Long, Count> counts() {
        return counts(null);
    }

    /** As {@link #counts()}, of the products of one row of seller only. */
    public Map<Long, Count> counts(@Nullable Long seller) {
        var counts = new HashMap<Long, Count>();
        jdbc.sql("""
                select p.category_id, count(*) as products, count(*) filter (where %s) as live
                from product p join seller s on s.id = p.seller_id
                where cast(:seller as bigint) is null or p.seller_id = :seller group by p.category_id
                """.formatted(ON_SALE)).param("seller", seller).query(rs -> {
                    counts.put(rs.getLong("category_id"), new Count(rs.getInt("products"), rs.getInt("live")));
                });
        return counts;
    }

    /** How many products on sale have no GST rate yet. With a GSTIN, their orders cannot be packed until they have. */
    public int onSaleWithoutGstRate() {
        return jdbc.sql("select count(*) from product p join seller s on s.id = p.seller_id where " + ON_SALE
                + " and p.gst_rate is null").query(Integer.class)
                .single();
    }

    /** The product somebody changed last, of one row of seller or of all, if there is one. */
    public Optional<Product> lastChanged(@Nullable Long seller) {
        return whole(jdbc.sql(PRODUCT + "where cast(:seller as bigint) is null or p.seller_id = :seller"
                + " order by p.changed_at desc, p.id desc limit 1").param("seller", seller, java.sql.Types.BIGINT)
                .query(Catalogue::row).list()).stream().findFirst();
    }

    /** The shop's own row of seller: the first one. */
    public long shopSeller() {
        return jdbc.sql("select min(id) from seller").query(Long.class).single();
    }

    /** The names shoppers see of every row of seller, the shop's own first. */
    public Map<Long, String> sellers() {
        var names = new LinkedHashMap<Long, String>();
        jdbc.sql("select id, name from seller order by id").query(rs -> {
            names.put(rs.getLong("id"), rs.getString("name"));
        });
        return names;
    }

    private List<Product> whole(List<Product> bare) {
        if (bare.isEmpty()) {
            return bare;
        }
        var ids = bare.stream().map(Product::id).toList();
        var variants = new HashMap<Long, List<Variant>>();
        var photos = new HashMap<Long, List<Photo>>();
        var videos = new HashMap<Long, List<Video>>();
        var tags = new HashMap<Long, List<Tag>>();
        var models = new HashMap<Long, Product.Model>();
        jdbc.sql("select * from product_variant where product_id in (:ids) order by position, id").param("ids", ids)
                .query(rs -> {
                    add(variants, rs, new Variant(rs.getLong("id"), rs.getString("sku"), rs.getString("colour"),
                            rs.getString("colour_hex"), rs.getString("size"), rs.getBoolean("active"), rs.getBigDecimal("mrp")));
                });
        jdbc.sql("select * from product_photo where product_id in (:ids) order by position, id").param("ids", ids)
                .query(rs -> {
                    add(photos, rs, new Photo(rs.getLong("id"), rs.getObject("media_id", UUID.class),
                            rs.getString("colour"), rs.getString("alt")));
                });
        jdbc.sql("select * from product_video where product_id in (:ids) order by position, id").param("ids", ids)
                .query(rs -> {
                    add(videos, rs, new Video(rs.getLong("id"), rs.getObject("media_id", UUID.class),
                            rs.getObject("poster_id", UUID.class), rs.getString("caption")));
                });
        jdbc.sql("select * from product_model where product_id in (:ids)").param("ids", ids)
                .query(rs -> {
                    models.put(rs.getLong("product_id"), new Product.Model(rs.getObject("media_id", UUID.class),
                            rs.getString("alt")));
                });
        jdbc.sql("select * from product_tag where product_id in (:ids) order by kind, value").param("ids", ids)
                .query(rs -> {
                    add(tags, rs, new Tag(rs.getString("kind"), rs.getString("value")));
                });
        return bare.stream().map(p -> new Product(p.id(), p.slug(), p.state(), p.version(), p.category(), p.name(),
                p.summary(), p.facts(), p.dispatchDays(), p.returnDays(), p.label(), p.tax(),
                variants.getOrDefault(p.id(), List.of()), photos.getOrDefault(p.id(), List.of()),
                videos.getOrDefault(p.id(), List.of()), models.get(p.id()), tags.getOrDefault(p.id(), List.of()),
                p.seller(), p.sells()))
                .toList();
    }

    private static <T> void add(Map<Long, List<T>> to, ResultSet rs, T what) throws SQLException {
        to.computeIfAbsent(rs.getLong("product_id"), id -> new ArrayList<>()).add(what);
    }

    private static Product row(ResultSet rs, int n) throws SQLException {
        var label = new Label(rs.getString("country_of_origin"), rs.getString("common_name"), rs.getString("net_quantity"),
                rs.getString("maker_role"), rs.getString("maker_name"), rs.getString("maker_address"),
                rs.getBigDecimal("unit_amount"), rs.getString("unit_name"), rs.getString("care_name"),
                rs.getString("care_address"), rs.getString("care_phone"), rs.getString("care_email"));
        return new Product(rs.getLong("id"), rs.getString("slug"),
                State.valueOf(rs.getString("state").toUpperCase(Locale.ROOT)), rs.getInt("version"),
                new Category(rs.getLong("category_id"), rs.getString("category_slug"), rs.getString("category_name")),
                rs.getString("name"), rs.getString("summary"), List.of((String[]) rs.getArray("facts").getArray()),
                rs.getInt("dispatch_days"), rs.getInt("return_days"), label,
                new Tax(rs.getString("hsn"), rs.getBigDecimal("gst_rate")), List.of(), List.of(), List.of(), null,
                List.of(), rs.getLong("seller_id"), rs.getBoolean("sells"));
    }
}
