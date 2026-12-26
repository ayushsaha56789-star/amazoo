package app.shop.catalogue;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import app.shop.catalogue.Product.Label;
import app.shop.catalogue.Product.State;
import app.shop.catalogue.Product.Tag;
import app.shop.catalogue.Product.Tax;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Changes products. Every change tells the other modules that the product is different now. */
@Service
public class CatalogueEditor {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    /** What the owner writes about a product. */
    public record Text(long category, String name, String summary, List<String> facts, int dispatchDays, int returnDays,
            Label label, Tax tax, List<Tag> tags) {}

    /** One colour in one size, as the owner writes it. */
    public record Choice(String sku, String colour, String colourHex, String size, @Nullable BigDecimal mrp) {}

    /** One colour in one size as the admin website sends it back. An id of 0 is a new one. */
    public record Edit(long id, String sku, String colour, String colourHex, String size, @Nullable BigDecimal mrp) {}

    private static final int LONGEST_DEPARTMENT = 40;

    CatalogueEditor(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    @Transactional
    public long addCategory(String name) {
        var plain = departmentName(0, name);
        int position = jdbc.sql("select coalesce(max(position), 0) + 10 from category").query(Integer.class).single();
        return jdbc.sql("insert into category (slug, name, position) values (:slug, :name, :position) returning id")
                .param("slug", freeSlug("category", plain)).param("name", plain).param("position", position)
                .query(Long.class).single();
    }

    /** The web address stays as it is, so links people have saved keep working. */
    @Transactional
    public void renameCategory(long id, String name) {
        var plain = departmentName(id, name);
        if (jdbc.sql("update category set name = :name where id = :id").param("name", plain).param("id", id).update() == 0) {
            throw new NotFound("This department does not exist any more.");
        }
        // the name of its department is a search word of every product
        jdbc.sql("select id from product where category_id = :id").param("id", id).query(Long.class).list()
                .forEach(this::changed);
    }

    /** The ids of all departments, in their new order. */
    @Transactional
    public void orderCategories(List<Long> ids) {
        reorder("category", "", 0, ids, "The departments changed in the meantime. Please open the page again.");
    }

    /** Only an empty department can go: a product always has one. */
    @Transactional
    public void removeCategory(long id) {
        int products = jdbc.sql("select count(*) from product where category_id = :id").param("id", id).query(Integer.class)
                .single();
        if (products > 0) {
            throw new Refused("department", products == 1
                    ? "This department still has 1 product. Move it to another department first."
                    : "This department still has " + products + " products. Move them to another department first.");
        }
        if (jdbc.sql("delete from category where id = :id").param("id", id).update() == 0) {
            throw new NotFound("This department does not exist any more.");
        }
    }

    /** A new draft of the shop's own. */
    @Transactional
    public long create(Text text) {
        return create(text, null);
    }

    /** A new draft of this row of seller; null: of the shop's own, the first row. */
    @Transactional
    public long create(Text text, @Nullable Long seller) {
        int position = jdbc.sql("select coalesce(max(position), 0) + 10 from product").query(Integer.class).single();
        long id = jdbc.sql("""
                insert into product (slug, seller_id, category_id, name, position)
                values (:slug, coalesce(:seller, (select min(id) from seller)), :category, :name, :position) returning id
                """)
                .param("slug", freeSlug("product", text.name())).param("seller", seller, java.sql.Types.BIGINT)
                .param("category", text.category())
                .param("name", text.name().strip()).param("position", position).query(Long.class).single();
        write(id, text);
        return id;
    }

    /** The version says which text the person was looking at, so two people never overwrite each other unseen. */
    @Transactional
    public void change(long id, int version, Text text) {
        int found = jdbc.sql("update product set version = version + 1 where id = :id and version = :version")
                .param("id", id).param("version", version).update();
        if (found == 0) {
            throw new Refused("version", "Someone else changed this product in the meantime. Please open it again.");
        }
        write(id, text);
        changed(id);
    }

    /** Makes the variants of a product exactly these. A variant that is gone is only switched off, its orders still need it. */
    @Transactional
    public void choices(long id, List<Choice> choices) {
        jdbc.sql("update product_variant set active = false where product_id = :id").param("id", id).update();
        for (int i = 0; i < choices.size(); i++) {
            var c = choices.get(i);
            jdbc.sql("""
                    insert into product_variant (product_id, sku, colour, colour_hex, size, position, active, mrp)
                    values (:id, :sku, :colour, :hex, :size, :position, true, :mrp)
                    on conflict (product_id, colour, size) do update set sku = excluded.sku, colour_hex = excluded.colour_hex,
                      position = excluded.position, active = true, mrp = excluded.mrp
                    """)
                    .param("id", id).param("sku", c.sku()).param("colour", c.colour()).param("hex", c.colourHex())
                    .param("size", c.size()).param("position", i).param("mrp", c.mrp(), java.sql.Types.NUMERIC).update();
        }
        changed(id);
    }

    /**
     * Makes the variants of a product exactly these. Each one keeps its price and stock, also when its colour or size is
     * renamed. A variant that is gone is only switched off: its orders still need it. The SKU of a switched-off variant
     * is given free for a new one.
     */
    @Transactional
    public void variants(long id, List<Edit> edits) {
        var mine = jdbc.sql("select id, colour, size from product_variant where product_id = :id").param("id", id)
                .query((rs, n) -> new Edit(rs.getLong("id"), "", rs.getString("colour"), "", rs.getString("size"), null))
                .list();
        var named = edits.stream().map(Edit::id).filter(e -> e != 0).collect(Collectors.toCollection(HashSet::new));
        if (named.stream().anyMatch(e -> mine.stream().noneMatch(m -> m.id() == e))) {
            throw new Refused("variants", "The sizes changed in the meantime. Please open the product again.");
        }
        var plain = new ArrayList<Edit>();
        var pairs = new HashSet<String>();
        var skus = new HashSet<String>();
        for (int i = 0; i < edits.size(); i++) {
            var e = edits.get(i);
            var colour = e.colour().strip();
            var size = e.size().strip();
            var sku = e.sku().strip();
            if (!pairs.add(colour.toLowerCase(Locale.ROOT) + "\n" + size.toLowerCase(Locale.ROOT))) {
                throw new Refused("variants[" + i + "].size", "This colour and size are in the list twice.");
            }
            if (!skus.add(sku.toLowerCase(Locale.ROOT))) {
                throw new Refused("variants[" + i + "].sku", "This SKU is in the list twice. Every size needs its own.");
            }
            // a new line for a colour and size this product had before brings the old one back, with its price and stock
            long reuse = e.id() != 0 ? e.id() : mine.stream()
                    .filter(m -> !named.contains(m.id()) && m.colour().equalsIgnoreCase(colour) && m.size().equalsIgnoreCase(size))
                    .mapToLong(Edit::id).findFirst().orElse(0);
            if (reuse != 0) {
                named.add(reuse);
            }
            plain.add(new Edit(reuse, sku, colour, e.colourHex().strip().toLowerCase(Locale.ROOT), size, e.mrp()));
        }
        for (int i = 0; i < plain.size(); i++) {
            freeSku(id, named, i, plain.get(i).sku());
        }
        if (!named.isEmpty()) {
            // out of the way first, so two of them can swap their sizes or SKUs
            jdbc.sql("update product_variant set sku = '~' || id, size = '~' || id where id in (:ids)").param("ids", named)
                    .update();
        }
        for (int i = 0; i < plain.size(); i++) {
            var e = plain.get(i);
            var row = jdbc.sql(e.id() != 0 ? """
                    update product_variant set sku = :sku, colour = :colour, colour_hex = :hex, size = :size,
                      position = :position, active = true, mrp = :mrp
                    where id = :variant
                    """ : """
                    insert into product_variant (product_id, sku, colour, colour_hex, size, position, active, mrp)
                    values (:id, :sku, :colour, :hex, :size, :position, true, :mrp)
                    returning id
                    """)
                    .param("id", id).param("variant", e.id()).param("sku", e.sku()).param("colour", e.colour())
                    .param("hex", e.colourHex()).param("size", e.size()).param("position", i)
                    .param("mrp", e.mrp(), java.sql.Types.NUMERIC);
            if (e.id() != 0) {
                row.update();
            } else {
                // a new one is kept too, or the line below would switch it off again at once
                named.add(row.query(Long.class).single());
            }
        }
        jdbc.sql("update product_variant set active = false where product_id = :id and not (id = any(:kept))")
                .param("id", id).param("kept", named.toArray(Long[]::new)).update();
        changed(id);
    }

    /** A SKU that a switched-off variant still has is given free. One that is in use elsewhere is refused. */
    private void freeSku(long product, Set<Long> kept, int line, String sku) {
        record Holder(long id, long product, boolean active, String name) {}
        var holders = jdbc.sql("""
                select v.id, v.product_id, v.active, p.name from product_variant v join product p on p.id = v.product_id
                where lower(v.sku) = lower(:sku)
                """).param("sku", sku)
                .query((rs, n) -> new Holder(rs.getLong("id"), rs.getLong("product_id"), rs.getBoolean("active"),
                        rs.getString("name")))
                .list();
        for (var h : holders) {
            if (kept.contains(h.id())) {
                continue;
            }
            if (h.active() && h.product() != product) {
                throw new Refused("variants[" + line + "].sku", "This SKU is already used by “" + h.name() + "”.");
            }
            jdbc.sql("update product_variant set sku = sku || '~' || id where id = :id").param("id", h.id()).update();
        }
    }

    @Transactional
    public void addPhoto(long id, UUID media, String colour, String alt) {
        jdbc.sql("""
                insert into product_photo (product_id, media_id, colour, alt, position)
                values (:id, :media, :colour, :alt, (select coalesce(max(position), 0) + 10 from product_photo where product_id = :id))
                """)
                .param("id", id).param("media", media).param("colour", colour).param("alt", alt).update();
        changed(id);
    }

    /** The caption says what the video shows, also for people who cannot see it. */
    @Transactional
    public void addVideo(long id, UUID media, UUID poster, String caption) {
        jdbc.sql("""
                insert into product_video (product_id, media_id, poster_id, caption, position)
                values (:id, :media, :poster, :caption, (select coalesce(max(position), 0) + 10 from product_video where product_id = :id))
                """)
                .param("id", id).param("media", media).param("poster", poster).param("caption", caption.strip()).update();
        changed(id);
    }

    @Transactional
    public void changePhoto(long product, long photo, String colour, String alt) {
        if (jdbc.sql("update product_photo set colour = :colour, alt = :alt where id = :photo and product_id = :product")
                .param("colour", colour.strip()).param("alt", alt.strip()).param("photo", photo).param("product", product)
                .update() == 0) {
            throw new NotFound("This photo is not there any more.");
        }
        changed(product);
    }

    /** The file stays: an old order may still show it. */
    @Transactional
    public void removePhoto(long product, long photo) {
        if (jdbc.sql("delete from product_photo where id = :photo and product_id = :product").param("photo", photo)
                .param("product", product).update() == 0) {
            throw new NotFound("This photo is not there any more.");
        }
        changed(product);
    }

    /** The ids of all photos of the product, in their new order. The first one is the one people see first. */
    @Transactional
    public void orderPhotos(long product, List<Long> photos) {
        reorder("product_photo", "product_id", product, photos,
                "The photos changed in the meantime. Please open the product again.");
        changed(product);
    }

    @Transactional
    public void changeVideo(long product, long video, String caption) {
        if (jdbc.sql("update product_video set caption = :caption where id = :video and product_id = :product")
                .param("caption", caption.strip()).param("video", video).param("product", product).update() == 0) {
            throw new NotFound("This video is not there any more.");
        }
        changed(product);
    }

    @Transactional
    public void removeVideo(long product, long video) {
        if (jdbc.sql("delete from product_video where id = :video and product_id = :product").param("video", video)
                .param("product", product).update() == 0) {
            throw new NotFound("This video is not there any more.");
        }
        changed(product);
    }

    @Transactional
    public void orderVideos(long product, List<Long> videos) {
        reorder("product_video", "product_id", product, videos,
                "The videos changed in the meantime. Please open the product again.");
        changed(product);
    }

    /** The product's 3D model, in place of the one it had. The alt says what the model shows, for people who cannot see it. */
    @Transactional
    public void setModel(long id, UUID media, String alt) {
        jdbc.sql("""
                insert into product_model (product_id, media_id, alt) values (:id, :media, :alt)
                on conflict (product_id) do update set media_id = excluded.media_id, alt = excluded.alt
                """)
                .param("id", id).param("media", media).param("alt", alt.strip()).update();
        changed(id);
    }

    @Transactional
    public void changeModel(long product, String alt) {
        if (jdbc.sql("update product_model set alt = :alt where product_id = :product").param("alt", alt.strip())
                .param("product", product).update() == 0) {
            throw new NotFound("This 3D model is not there any more.");
        }
        changed(product);
    }

    /** The file stays, as the files of photos do. */
    @Transactional
    public void removeModel(long product) {
        if (jdbc.sql("delete from product_model where product_id = :product").param("product", product).update() == 0) {
            throw new NotFound("This 3D model is not there any more.");
        }
        changed(product);
    }

    @Transactional
    public void state(long id, State state) {
        jdbc.sql("update product set state = :state, changed_at = now() where id = :id")
                .param("state", state.name().toLowerCase(Locale.ROOT)).param("id", id).update();
        changed(id);
    }

    private void write(long id, Text t) {
        var l = t.label();
        int found = jdbc.sql("""
                update product set category_id = :category, name = :name, summary = :summary, facts = :facts,
                  dispatch_days = :dispatch, return_days = :returns, country_of_origin = :origin, common_name = :common,
                  net_quantity = :quantity, maker_role = :role, maker_name = :maker, maker_address = :address,
                  unit_amount = :unit, unit_name = :unitName, care_name = :care, care_address = :careAddress,
                  care_phone = :phone, care_email = :email, hsn = :hsn, gst_rate = :rate, changed_at = now()
                where id = :id
                """)
                .param("id", id).param("category", t.category()).param("name", t.name().strip())
                .param("summary", t.summary().strip()).param("facts", t.facts().toArray(String[]::new))
                .param("dispatch", t.dispatchDays()).param("returns", t.returnDays())
                .param("origin", l.countryOfOrigin()).param("common", l.commonName()).param("quantity", l.netQuantity())
                .param("role", l.makerRole()).param("maker", l.makerName()).param("address", l.makerAddress())
                .param("unit", l.unitAmount(), java.sql.Types.NUMERIC).param("unitName", l.unitName())
                .param("care", l.careName()).param("careAddress", l.careAddress()).param("phone", l.carePhone())
                .param("email", l.careEmail()).param("hsn", t.tax().hsn())
                .param("rate", t.tax().gstRate(), java.sql.Types.NUMERIC).update();
        if (found == 0) {
            throw new NotFound("This product does not exist.");
        }
        jdbc.sql("delete from product_tag where product_id = :id").param("id", id).update();
        for (var tag : t.tags()) {
            jdbc.sql("insert into product_tag (product_id, kind, value) values (:id, :kind, :value) on conflict do nothing")
                    .param("id", id).param("kind", tag.kind()).param("value", tag.value().strip().toLowerCase(Locale.ROOT)).update();
        }
    }

    /**
     * The products of this row of seller (null: of every seller but the shop) may have gone on sale or off it, as the
     * seller was stopped or the commission changed: the search, and the price alerts, read them again.
     */
    public void sellingChanged(@Nullable Long seller) {
        jdbc.sql("select id from product where " + (seller == null ? "seller_id <> (select min(id) from seller)"
                : "seller_id = :seller")).param("seller", seller, java.sql.Types.BIGINT).query(Long.class).list()
                .forEach(this::changed);
    }

    private void changed(long id) {
        events.publishEvent(new ProductChanged(id));
    }

    /** All rows, or all rows of one product, get the order of these ids. A list that is not all of them is old. */
    private void reorder(String table, String owner, long ownerId, List<Long> ids, String old) {
        var all = jdbc.sql("select id from " + table + (owner.isEmpty() ? "" : " where " + owner + " = :owner"))
                .param("owner", ownerId).query(Long.class).set();
        if (ids.size() != all.size() || !all.equals(Set.copyOf(ids))) {
            throw new Refused("order", old);
        }
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("update " + table + " set position = :position where id = :id").param("position", (i + 1) * 10)
                    .param("id", ids.get(i)).update();
        }
    }

    /** Without spaces at the ends, and not the name of another department, also not in other capitals. */
    private String departmentName(long id, String name) {
        var plain = name.strip().replaceAll("\\s+", " ");
        if (plain.isEmpty()) {
            throw new Refused("name", "Please give the department a name.");
        }
        if (plain.length() > LONGEST_DEPARTMENT) {
            throw new Refused("name", "A department name has at most " + LONGEST_DEPARTMENT + " letters.");
        }
        jdbc.sql("select name from category where lower(name) = lower(:name) and id <> :id").param("name", plain)
                .param("id", id).query(String.class).optional().ifPresent(taken -> {
                    throw new Refused("name", "There is already a department called “" + taken + "”.");
                });
        return plain;
    }

    /** "Wide umbrella, one-hand open" becomes wide-umbrella-one-hand-open, with a number behind it if that is taken. */
    private String freeSlug(String table, String name) {
        var plain = Normalizer.normalize(name, Normalizer.Form.NFD).toLowerCase(Locale.ROOT)
                .replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        var slug = plain.isEmpty() ? table : plain;
        var taken = jdbc.sql("select slug from " + table + " where slug = :slug or slug like :slug || '-%'")
                .param("slug", slug).query(String.class).set();
        var free = slug;
        for (int n = 2; taken.contains(free); n++) {
            free = slug + "-" + n;
        }
        return free;
    }
}
