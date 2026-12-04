package app.shop.storefront;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import app.shop.ShopTest;
import app.shop.cart.Carts;
import app.shop.customer.Customers;
import app.shop.customer.Phone;
import app.shop.wishlist.Wishes;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@ShopTest
@Transactional
class TidyTests {

    @Autowired
    Tidy tidy;

    @Autowired
    Carts carts;

    @Autowired
    Wishes wishes;

    @Autowired
    Customers customers;

    @Autowired
    JdbcClient jdbc;

    @Test
    void whatAGuestKeptGoesAMonthAfterItsLastChangeAndWhatAnAccountKeptStays() {
        var old = UUID.randomUUID();
        var recent = UUID.randomUUID();
        var account = customers.signIn(Phone.of("9876077001")).owner();
        keep(old, "31 days");
        keep(recent, "29 days");
        keep(account, "400 days");
        for (var list : List.of("cart", "wishlist")) {
            jdbc.sql("insert into " + list + "_change (owner, key, at) values (:o, :k, now() - interval '25 hours')")
                    .param("o", recent).param("k", UUID.randomUUID()).update();
            jdbc.sql("insert into " + list + "_change (owner, key) values (:o, :k)")
                    .param("o", recent).param("k", UUID.randomUUID()).update();
        }

        tidy.tidy();

        assertThat(carts.has(old)).isFalse();
        assertThat(wishes.has(old)).isFalse();
        assertThat(carts.has(recent)).isTrue();
        assertThat(wishes.has(recent)).isTrue();
        assertThat(carts.has(account)).isTrue();
        assertThat(wishes.has(account)).isTrue();
        // the keys that keep a change from counting twice are forgotten after a day
        for (var list : List.of("cart", "wishlist")) {
            assertThat(jdbc.sql("select count(*) from " + list + "_change where owner = :o").param("o", recent)
                    .query(Integer.class).single()).isOne();
        }
    }

    /** A cart and a wishlist for "owner", last changed "ago". */
    private void keep(UUID owner, String ago) {
        for (var list : List.of("cart", "wishlist")) {
            jdbc.sql("insert into " + list + " (owner) values (:o) on conflict do nothing").param("o", owner).update();
            jdbc.sql("update " + list + " set changed_at = now() - cast(:ago as interval) where owner = :o")
                    .param("ago", ago).param("o", owner).update();
        }
    }
}
