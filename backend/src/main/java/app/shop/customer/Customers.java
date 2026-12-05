package app.shop.customer;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import app.shop.messages.Outbox;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The accounts of shoppers. The phone number is the account: the first sign-in makes it. An account may add an email
 * address, confirmed with a code sent to it; what the shop texts them then goes there too.
 */
@Service
public class Customers implements Outbox.Addresses {

    /** What a shopper is told beside the box for the number. Kept word for word with each account. */
    public static final String NOTICE = "Your number is used to sign you in and to send you the texts you ask for."
            + " Only the services that carry our texts and parcels get it: it is never sold, and never used for adverts.";

    /** What a shopper is told beside the box for an email address. Kept word for word when they add one. */
    public static final String EMAIL_NOTICE = "We email you what we text you: your orders, returns and complaints, and"
            + " the alerts you ask for. Never adverts. Remove the address here to stop the emails.";

    /** An email address with a name, an @, and a domain with a dot in it, without spaces. */
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+");

    /** The longest an email address can be. */
    static final int LONGEST = 254;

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

    @Override
    public Optional<String> emailOf(String phone) {
        return jdbc.sql("select email from customer where phone = :phone and email is not null")
                .param("phone", phone)
                .query(String.class)
                .optional();
    }

    /** The email address an account confirmed, if it has one. */
    public Optional<String> email(long customer) {
        return jdbc.sql("select email from customer where id = :customer and email is not null")
                .param("customer", customer)
                .query(String.class)
                .optional();
    }

    /**
     * Keeps an email address whose code was right with the account, in place of one it had, and what the shopper was
     * told when they added it, word for word and with the date.
     */
    @Transactional
    public void keepEmail(long customer, String email) {
        jdbc.sql("update customer set email = :email, email_at = now() where id = :customer")
                .param("email", email)
                .param("customer", customer)
                .update();
        jdbc.sql("insert into consent (customer_id, purpose, wording) values (:customer, 'email', :wording)")
                .param("customer", customer)
                .param("wording", EMAIL_NOTICE)
                .update();
    }

    /**
     * Takes an email address off the account, when it is still the account's: nothing more is emailed to it. An older
     * page cannot remove an address that came after it.
     */
    public void dropEmail(long customer, String email) {
        jdbc.sql("update customer set email = null, email_at = null where id = :customer and email = :email")
                .param("customer", customer)
                .param("email", email)
                .update();
    }

    /** What a shopper agreed to, word for word, and when. */
    public record Consent(String purpose, String wording, Instant given) {}

    /**
     * What the shop keeps with an account itself, for the copy of its shopper's data: the number, the email address and
     * when it was confirmed, when the account was made and last signed in to, and what the shopper agreed to.
     */
    public record About(String phone, @Nullable String email, @Nullable Instant emailConfirmed, Instant made,
            Instant lastSignIn, List<Consent> agreed) {}

    public About about(long customer) {
        var agreed = jdbc.sql("""
                select purpose, wording, given_at from consent where customer_id = :customer order by given_at, id
                """)
                .param("customer", customer)
                .query((rs, n) -> new Consent(rs.getString("purpose"), rs.getString("wording"),
                        rs.getTimestamp("given_at").toInstant()))
                .list();
        return jdbc.sql("select phone, email, email_at, created_at, seen_at from customer where id = :customer")
                .param("customer", customer)
                .query((rs, n) -> {
                    var confirmed = rs.getTimestamp("email_at");
                    return new About(rs.getString("phone"), rs.getString("email"),
                            confirmed == null ? null : confirmed.toInstant(), rs.getTimestamp("created_at").toInstant(),
                            rs.getTimestamp("seen_at").toInstant(), agreed);
                })
                .single();
    }

    /**
     * Deletes an account with what is kept for it alone: what its shopper agreed to, the browsers it is signed in on,
     * its alerts and its complaints. Its orders must be set apart first, for the law (see the orders module). Its number
     * in the database goes on the list of deleted accounts.
     */
    @Transactional
    public void forget(long customer) {
        jdbc.sql("delete from customer where id = :customer").param("customer", customer).update();
        jdbc.sql("""
                insert into erased_account (customer_id) values (:customer)
                on conflict (customer_id) do update set erased_at = now()
                """)
                .param("customer", customer)
                .update();
    }

    /** The accounts on the list of deleted ones that are here again, as an older backup was brought back. */
    public List<Customer> back() {
        return jdbc.sql("""
                select c.id, c.phone, c.owner from customer c
                join erased_account e on e.customer_id = c.id and c.created_at < e.erased_at
                order by c.id
                """)
                .query((rs, n) -> new Customer(rs.getLong("id"), new Phone(rs.getString("phone")),
                        rs.getObject("owner", UUID.class)))
                .list();
    }

    /** An email address as typed, without spaces around it and in small letters. Refused when it cannot be one. */
    public static String email(@Nullable String typed) {
        var email = typed == null ? "" : typed.strip().toLowerCase(Locale.ROOT);
        if (email.isEmpty()) {
            throw new Refused("email", "Please type your email address.");
        }
        if (email.length() > LONGEST || !EMAIL.matcher(email).matches()) {
            throw new Refused("email", "Type an email address, such as name@example.com.");
        }
        return email;
    }
}
