package app.shop.staff;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog.Change;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What an owner does with the accounts of the others. Nobody can lock themselves out, and one owner always remains. The
 * accounts of sellers are no part of the staff: they are made and switched off on the Sellers page, never here.
 */
@Service
class Team {

    private static final String GONE = "This account does not exist.";
    private static final String SELLERS = "This is the account of a seller. It is looked after on the Sellers page.";

    private final Accounts accounts;
    private final ActivityLog activity;
    private final JdbcClient jdbc;

    /** "waiting": has not chosen a password yet. "phone": has the app for the codes. */
    record Member(long id, String name, String email, List<Role> roles, boolean active, boolean waiting, boolean phone,
            boolean link, @Nullable Instant lastIn) {}

    record RoleInfo(Role role, String name, String about) {}

    record View(List<Member> people, List<RoleInfo> roles) {}

    /** The link goes after the address of the admin website: /invitation#token. It is shown only this one time. */
    record Link(long id, String token) {}

    Team(Accounts accounts, ActivityLog activity, JdbcClient jdbc) {
        this.accounts = accounts;
        this.activity = activity;
        this.jdbc = jdbc;
    }

    View view() {
        var people = accounts.all().stream().filter(a -> !SellerAccounts.seller(a.roles()))
                .map(a -> new Member(a.id(), a.name(), a.email(), a.roles().stream().sorted().toList(), a.active(),
                        a.password() == null, a.secret() != null, accounts.waitsForLink(a.id()), a.lastIn()))
                .toList();
        return new View(people, roles());
    }

    @Transactional
    Link invite(String name, String email, Set<Role> roles) {
        var clean = SignIn.name(name);
        var mail = SignIn.email(email);
        needsRoles(roles);
        if (accounts.find(mail).isPresent()) {
            throw new Refused("email", "There is an account with this e-mail address already.");
        }
        long id = accounts.add(clean, mail, roles);
        activity.write("staff", id, "Invited " + clean + " (" + mail + ") to work on: " + words(roles) + ".");
        return new Link(id, accounts.link(id, true));
    }

    @Transactional
    void change(Person who, long id, String name, Set<Role> roles) {
        var a = staff(id);
        var clean = SignIn.name(name);
        needsRoles(roles);
        if (who.id() == id && !roles.equals(a.roles())) {
            throw new Refused("roles", "Nobody can change their own work. Please ask another owner.");
        }
        var owners = accounts.owners();
        if (a.active() && a.roles().contains(Role.OWNER) && !roles.contains(Role.OWNER) && owners.size() == 1) {
            throw new Refused("roles", "The shop needs at least one owner who can sign in.");
        }
        var changes = new ArrayList<Change>();
        if (!clean.equals(a.name())) {
            changes.add(new Change("Name", a.name(), clean));
        }
        if (!roles.equals(a.roles())) {
            changes.add(new Change("Works on", words(a.roles()), words(roles)));
        }
        if (!changes.isEmpty()) {
            accounts.change(id, clean, roles);
            activity.write("staff", id, "Changed the account of " + clean + ".", changes);
        }
    }

    @Transactional
    void active(Person who, long id, boolean active) {
        var a = staff(id);
        if (a.active() == active) {
            return;
        }
        if (!active && who.id() == id) {
            throw new Refused("active", "Nobody can switch off their own account. Please ask another owner.");
        }
        if (!active && a.roles().contains(Role.OWNER) && accounts.owners().size() == 1) {
            throw new Refused("active", "The shop needs at least one owner who can sign in.");
        }
        accounts.active(id, active);
        if (!active) {
            accounts.dropLinks(id);
        }
        activity.write("staff", id, active ? "Switched the account of " + a.name() + " on again."
                : "Switched off the account of " + a.name() + ". " + a.name() + " cannot sign in any more.");
    }

    /** For a forgotten password, or with "phone" also for a lost phone. The old password works until the link is used. */
    @Transactional
    Link link(long id, boolean phone) {
        var a = staff(id);
        if (!a.active()) {
            throw new Refused("active", "Please switch the account on first.");
        }
        activity.write("staff", id, "Made a new link for " + a.name() + " to choose a password"
                + (phone ? " and set up a new phone." : "."));
        return new Link(id, accounts.link(id, phone || a.secret() == null));
    }

    /** A member of the staff: never a seller's account. */
    private Account staff(long id) {
        var a = accounts.find(id).orElseThrow(() -> new NotFound(GONE));
        if (SellerAccounts.seller(a.roles())) {
            throw new Refused("roles", SELLERS);
        }
        return a;
    }

    /** The work of the staff; a seller's is given on the Sellers page. */
    private List<RoleInfo> roles() {
        return jdbc.sql("select code, name, about from role where code <> 'seller' order by position")
                .query((rs, n) -> new RoleInfo(Role.of(rs.getString("code")), rs.getString("name"), rs.getString("about")))
                .list();
    }

    private String words(Set<Role> roles) {
        Map<Role, String> names = new LinkedHashMap<>();
        roles().forEach(r -> names.put(r.role(), r.name()));
        return names.entrySet().stream().filter(e -> roles.contains(e.getKey())).map(Map.Entry::getValue)
                .collect(Collectors.joining(", "));
    }

    private static void needsRoles(Set<Role> roles) {
        if (roles.isEmpty()) {
            throw new Refused("roles", "Please choose what this person works on.");
        }
        if (roles.contains(Role.SELLER)) {
            throw new Refused("roles", "A seller's account is made on the Sellers page, from the seller's application.");
        }
    }
}
