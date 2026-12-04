package app.shop.staff;

import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The owners of the shop, as the rest of the shop may know them: to tell them what only they need to hear. */
@Service
public class Owners {

    private final JdbcClient jdbc;

    Owners(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The email addresses of the owners whose accounts are active, the first owner first. */
    public List<String> emails() {
        return jdbc.sql("""
                select s.email from staff s
                join staff_role r on r.staff_id = s.id
                where r.role = 'owner' and s.active
                order by s.id
                """)
                .query(String.class)
                .list();
    }

    /** The email address of an owner, by the id of their account; nothing for anybody else. */
    public Optional<String> email(long id) {
        return jdbc.sql("""
                select s.email from staff s
                join staff_role r on r.staff_id = s.id
                where s.id = :id and r.role = 'owner'
                """)
                .param("id", id)
                .query(String.class)
                .optional();
    }
}
