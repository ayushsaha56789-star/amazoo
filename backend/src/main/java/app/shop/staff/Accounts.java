package app.shop.staff;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The staff accounts in the database. Every change of a password, a phone or of being switched on ends older sign-ins. */
@Component
class Accounts {

    static final Duration LINK = Duration.ofDays(3);

    private static final String SELECT = """
            select s.id, s.name, s.email, s.password, s.secret, s.active, s.stamp, s.last_in,
                   array(select r.role from staff_role r where r.staff_id = s.id order by r.role) as roles,
                   (select count(*) from staff_spare p where p.staff_id = s.id) as spares
            from staff s
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    /** What a link that somebody got by e-mail or message allows. */
    record Link(long account, boolean newPhone) {}

    Accounts(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** True while nobody can sign in with a password. Accounts made for trying things out have none. */
    boolean none() {
        return jdbc.sql("select not exists (select 1 from staff where password is not null)").query(Boolean.class).single();
    }

    Optional<Account> find(long id) {
        return jdbc.sql(SELECT + " where s.id = :id").param("id", id).query(Accounts::account).optional();
    }

    Optional<Account> find(String email) {
        return jdbc.sql(SELECT + " where s.email = :email").param("email", email).query(Accounts::account).optional();
    }

    List<Account> all() {
        return jdbc.sql(SELECT + " order by s.active desc, lower(s.name), s.id").query(Accounts::account).list();
    }

    long add(String name, String email, Set<Role> roles) {
        long id = jdbc.sql("insert into staff (name, email) values (:name, :email) returning id")
                .param("name", name).param("email", email).query(Long.class).single();
        roles(id, roles);
        return id;
    }

    void change(long id, String name, Set<Role> roles) {
        jdbc.sql("update staff set name = :name where id = :id").param("id", id).param("name", name).update();
        jdbc.sql("delete from staff_role where staff_id = :id").param("id", id).update();
        roles(id, roles);
    }

    /** For a change that looks at all accounts first: nobody else changes them until it is finished. */
    void lock() {
        jdbc.sql("lock table staff in share row exclusive mode").update();
    }

    /** The owners who can still sign in. Held until the change is finished, so two owners never switch each other off. */
    List<Long> owners() {
        return jdbc.sql("""
                select s.id from staff s join staff_role r on r.staff_id = s.id
                where r.role = 'owner' and s.active order by s.id for update of s
                """).query(Long.class).list();
    }

    void active(long id, boolean active) {
        jdbc.sql("update staff set active = :active, stamp = gen_random_uuid() where id = :id")
                .param("id", id).param("active", active).update();
    }

    void password(long id, String hash) {
        jdbc.sql("update staff set password = :hash, stamp = gen_random_uuid() where id = :id")
                .param("id", id).param("hash", hash).update();
    }

    /** A new phone: the codes of the old one and its spare codes stop working. */
    void phone(long id, byte @Nullable [] locked, long step, List<String> spares) {
        jdbc.sql("update staff set secret = :secret, step = :step, stamp = gen_random_uuid() where id = :id")
                .param("id", id).param("secret", locked, java.sql.Types.BINARY).param("step", step).update();
        spares(id, spares);
    }

    void spares(long id, List<String> spares) {
        jdbc.sql("delete from staff_spare where staff_id = :id").param("id", id).update();
        for (var code : spares) {
            jdbc.sql("insert into staff_spare (staff_id, hash) values (:id, :hash)")
                    .param("id", id).param("hash", Secrets.hashOfCode(code)).update();
        }
    }

    /** A code of the app works once: only a later one is taken. */
    boolean use(long id, long step) {
        return jdbc.sql("update staff set step = :step where id = :id and step < :step")
                .param("id", id).param("step", step).update() == 1;
    }

    /** A spare code works once. */
    boolean spend(long id, String code) {
        return jdbc.sql("delete from staff_spare where staff_id = :id and hash = :hash")
                .param("id", id).param("hash", Secrets.hashOfCode(code)).update() == 1;
    }

    void signedIn(long id) {
        jdbc.sql("update staff set last_in = :now where id = :id").param("id", id).param("now", now()).update();
    }

    /** Makes a link that replaces the older ones of this account. Only its hash is kept. */
    String link(long id, boolean newPhone) {
        var token = Secrets.token();
        jdbc.sql("delete from staff_link where staff_id = :id or until < :now").param("id", id).param("now", now()).update();
        jdbc.sql("insert into staff_link (hash, staff_id, new_phone, until) values (:hash, :id, :phone, :until)")
                .param("hash", Secrets.hash(token)).param("id", id).param("phone", newPhone)
                .param("until", now().plus(LINK)).update();
        return token;
    }

    Optional<Link> link(String token) {
        return jdbc.sql("select staff_id, new_phone from staff_link where hash = :hash and until > :now")
                .param("hash", Secrets.hash(token)).param("now", now())
                .query((rs, n) -> new Link(rs.getLong("staff_id"), rs.getBoolean("new_phone"))).optional();
    }

    /** Takes the link away. False when somebody else was faster with it. */
    boolean useLink(String token) {
        return jdbc.sql("delete from staff_link where hash = :hash and until > :now")
                .param("hash", Secrets.hash(token)).param("now", now()).update() == 1;
    }

    /** Notes that SHOP_STAFF_RESCUE made a link for this account. False when it did already, at an earlier start. */
    boolean rescued(long id) {
        return jdbc.sql("update staff set rescued_at = :now where id = :id and rescued_at is null")
                .param("id", id).param("now", now()).update() == 1;
    }

    /** The server started without SHOP_STAFF_RESCUE: when it names an owner again, it makes a link again. */
    void rescuedNobody() {
        jdbc.sql("update staff set rescued_at = null where rescued_at is not null").update();
    }

    boolean waitsForLink(long id) {
        return jdbc.sql("select exists (select 1 from staff_link where staff_id = :id and until > :now)")
                .param("id", id).param("now", now()).query(Boolean.class).single();
    }

    void dropLinks(long id) {
        jdbc.sql("delete from staff_link where staff_id = :id").param("id", id).update();
    }

    private void roles(long id, Set<Role> roles) {
        for (var role : roles) {
            jdbc.sql("insert into staff_role (staff_id, role) values (:id, :role)").param("id", id).param("role", role.code())
                    .update();
        }
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static Account account(ResultSet rs, int row) throws SQLException {
        var roles = EnumSet.noneOf(Role.class);
        Arrays.stream((String[]) rs.getArray("roles").getArray()).map(Role::of).forEach(roles::add);
        var lastIn = rs.getObject("last_in", OffsetDateTime.class);
        return new Account(rs.getLong("id"), rs.getString("name"), rs.getString("email"), rs.getString("password"),
                rs.getBytes("secret"), rs.getBoolean("active"), rs.getObject("stamp", UUID.class), Set.copyOf(roles),
                rs.getInt("spares"), lastIn == null ? null : lastIn.toInstant());
    }
}
