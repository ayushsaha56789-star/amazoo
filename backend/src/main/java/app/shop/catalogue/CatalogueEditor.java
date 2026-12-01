package app.shop.catalogue;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import app.shop.catalogue.Product.Label;
import app.shop.catalogue.Product.State;
import app.shop.catalogue.Product.Tag;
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
            Label label, List<Tag> tags) {}

    /** One colour in one size, as the owner writes it. */
    public record Choice(String sku, String colour, String colourHex, String size, @Nullable BigDecimal mrp) {}

    CatalogueEditor(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    @Transactional
    public long addCategory(String name) {
        int position = jdbc.sql("select coalesce(max(position), 0) + 10 from category").query(Integer.class).single();
        return jdbc.sql("insert into category (slug, name, position) values (:slug, :name, :position) returning id")
                .param("slug", freeSlug("category", name)).param("name", name.strip()).param("position", position)
                .query(Long.class).single();
    }

    @Transactional
    public long create(Text text) {
        int position = jdbc.sql("select coalesce(max(position), 0) + 10 from product").query(Integer.class).single();
        long id = jdbc.sql("""
                insert into product (slug, seller_id, category_id, name, position)
                values (:slug, (select min(id) from seller), :category, :name, :position) returning id
                """)
                .param("slug", freeSlug("product", text.name())).param("category", text.category())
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
                  care_phone = :phone, care_email = :email, changed_at = now()
                where id = :id
                """)
                .param("id", id).param("category", t.category()).param("name", t.name().strip())
                .param("summary", t.summary().strip()).param("facts", t.facts().toArray(String[]::new))
                .param("dispatch", t.dispatchDays()).param("returns", t.returnDays())
                .param("origin", l.countryOfOrigin()).param("common", l.commonName()).param("quantity", l.netQuantity())
                .param("role", l.makerRole()).param("maker", l.makerName()).param("address", l.makerAddress())
                .param("unit", l.unitAmount(), java.sql.Types.NUMERIC).param("unitName", l.unitName())
                .param("care", l.careName()).param("careAddress", l.careAddress()).param("phone", l.carePhone())
                .param("email", l.careEmail()).update();
        if (found == 0) {
            throw new NotFound("This product does not exist.");
        }
        jdbc.sql("delete from product_tag where product_id = :id").param("id", id).update();
        for (var tag : t.tags()) {
            jdbc.sql("insert into product_tag (product_id, kind, value) values (:id, :kind, :value) on conflict do nothing")
                    .param("id", id).param("kind", tag.kind()).param("value", tag.value().strip().toLowerCase(Locale.ROOT)).update();
        }
    }

    private void changed(long id) {
        events.publishEvent(new ProductChanged(id));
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
