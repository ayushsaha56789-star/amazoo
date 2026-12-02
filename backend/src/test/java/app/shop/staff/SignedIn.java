package app.shop.staff;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

import app.shop.staff.Tickets.Ticket;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;

/**
 * For tests of the admin website: the session of somebody who has done both steps of signing in. Give it to a request
 * with {@code .session(...)}, and add {@code .with(csrf())} to everything that changes something.
 */
public final class SignedIn {

    private SignedIn() {}

    /** A new account that works on these things, signed in. With no roles it may only read. */
    public static MockHttpSession as(JdbcClient jdbc, Role... roles) {
        var work = Arrays.stream(roles).map(Role::code).collect(Collectors.joining(" "));
        long id = jdbc.sql("insert into staff (name, email) values (:name, :email) returning id")
                .param("name", "Test " + (work.isEmpty() ? "reader" : work))
                .param("email", "staff-" + UUID.randomUUID() + "@test.invalid")
                .query(Long.class).single();
        for (var role : roles) {
            jdbc.sql("insert into staff_role (staff_id, role) values (:id, :role)").param("id", id).param("role", role.code())
                    .update();
        }
        var stamp = jdbc.sql("select stamp from staff where id = :id").param("id", id).query(UUID.class).single();
        var session = new MockHttpSession();
        session.setAttribute(Tickets.TICKET, new Ticket(id, stamp, Instant.now(), true));
        return session;
    }

    /** The id of the account of such a session, as the log names it in "staffId". */
    public static long account(MockHttpSession session) {
        return ((Ticket) session.getAttribute(Tickets.TICKET)).id();
    }
}
