package app.shop.customer;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The accounts of shoppers. The phone number is the account: the first sign-in makes it. */
@Service
public class Customers {

    /** What a shopper is told beside the box for the number. Kept word for word with each account. */
    public static final String NOTICE = "Your number is used to sign you in and to send you the texts you ask for."
            + " It is never shared, and never used for adverts.";

    /** "owner" is whose cart and wishlist they are, as with a guest. It never leaves the server. */
    public record Customer(long id, Phone phone, UUID owner) {}

    private final JdbcClient jdbc;

    Customers(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The account of a phone, when it has one. */
    public Optional<Customer> find(Phone phone) {
        return jdbc.sql("select id, owner from customer where phone = :phone")
                .param("phone", phone.number())
                .query((rs, n) -> new Customer(rs.getLong("id"), phone, rs.getObject("owner", UUID.class)))
                .optional();
    }

    /** The account of a phone whose code was right; a new one the first time. */
    @Transactional
    public Customer signIn(Phone phone) {
        var customer = jdbc.sql("""
                insert into customer (phone) values (:phone)
                on conflict (phone) do update set seen_at = now()
                returning id, owner
                """)
                .param("phone", phone.number())
                .query((rs, n) -> new Customer(rs.getLong("id"), phone, rs.getObject("owner", UUID.class)))
                .single();
        jdbc.sql("""
                insert into consent (customer_id, purpose, wording)
                select :customer, 'sign-in', :wording
                where not exists (
                  select 1 from consent where customer_id = :customer and purpose = 'sign-in' and wording = :wording
                )
                """)
                .param("customer", customer.id())
                .param("wording", NOTICE)
                .update();
        return customer;
    }
}
