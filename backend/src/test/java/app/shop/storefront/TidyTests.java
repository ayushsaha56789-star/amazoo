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

    /**
     * An account that was deleted, and is here again as an older backup was brought back, goes again within the hour.
     * One that got the same number in the database after the deletion is somebody else's, and stays.
     */
    @Test
    void aDeletedAccountThatAnOlderBackupBroughtBackGoesAgain() {
        var back = customers.signIn(Phone.of("9876077002"));
        var newer = customers.signIn(Phone.of("9876077003"));
        // the test runs in one transaction: now() is the same moment throughout
        erased(back.id(), "now() + interval '1 minute'");
        erased(newer.id(), "now() - interval '1 day'");
        keep(back.owner(), "1 day");

        tidy.tidy();

        assertThat(jdbc.sql("select id from customer where id in (:ids)").param("ids", List.of(back.id(), newer.id()))
                .query(Long.class).list()).containsExactly(newer.id());
        assertThat(carts.has(back.owner())).isFalse();
        assertThat(wishes.has(back.owner())).isFalse();
        assertThat(customers.back()).isEmpty();
    }

    private void erased(long customer, String at) {
        jdbc.sql("insert into erased_account (customer_id, erased_at) values (:c, " + at + ")").param("c", customer)
                .update();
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
