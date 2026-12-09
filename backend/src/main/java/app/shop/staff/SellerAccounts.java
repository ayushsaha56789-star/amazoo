package app.shop.staff;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The accounts of sellers on the admin website. A seller signs in as the staff do, with a password and the codes of an
 * app, but does only the work of a seller: it sees its own seller page and nothing of the shop's work. Only the Sellers
 * page of the owners makes, links and switches off these accounts; the Team page leaves them alone.
 */
@Service
public class SellerAccounts {

    private final Accounts accounts;
    private final ActivityLog activity;

    /** How long a link works. */
    public static final long LINK_DAYS = Accounts.LINK.toDays();

    /** The link goes after the address of the admin website: /invitation#token. */
    public record Invitation(long account, String token) {}

    /** "waiting": has not chosen a password yet. "link": an invitation or a new link is still open. */
    public record State(boolean active, boolean waiting, boolean link, @Nullable Instant lastIn) {}

    SellerAccounts(Accounts accounts, ActivityLog activity) {
        this.accounts = accounts;
        this.activity = activity;
    }

    /** True for the account of a seller, which is no member of the staff. */
    public static boolean seller(Set<Role> roles) {
        return roles.contains(Role.SELLER) && !roles.contains(Role.OWNER);
    }

    /**
     * Makes the account of a seller, with only the work of a seller, and a link to choose a password and set up the app.
     * A seller who was stopped before and is approved again gets the old account back, switched on, with a new link.
     */
    @Transactional
    public Invitation invite(String name, String email) {
        var clean = SignIn.name(name);
        var mail = SignIn.email(email);
        var found = accounts.find(mail);
        long id;
        if (found.isPresent()) {
            var a = found.get();
            if (!seller(a.roles())) {
                throw new Refused("email", "This e-mail address belongs to an account of the staff. A seller needs an "
                        + "e-mail address of their own.");
            }
            if (a.active()) {
                throw new Refused("email", "A seller account with this e-mail address is in use already.");
            }
            id = a.id();
            accounts.change(id, clean, EnumSet.of(Role.SELLER));
            accounts.active(id, true);
            activity.write("staff", id, "Switched the seller account of " + clean + " (" + mail + ") on again.");
        } else {
            id = accounts.add(clean, mail, EnumSet.of(Role.SELLER));
            activity.write("staff", id, "Made a seller account for " + clean + " (" + mail + ").");
        }
        return new Invitation(id, accounts.link(id, true));
    }

    /** A new link, for an invitation that ran out, a forgotten password or a lost phone. */
    @Transactional
    public Invitation link(long account) {
        var a = sellers(account);
        if (!a.active()) {
            throw new Refused("active", "This seller account is switched off.");
        }
        activity.write("staff", account, "Made a new link for the seller account of " + a.name() + ".");
        return new Invitation(account, accounts.link(account, true));
    }

    /** Ends every sign-in of the account and every link it still has. */
    @Transactional
    public void off(long account) {
        var a = sellers(account);
        if (!a.active()) {
            return;
        }
        accounts.active(account, false);
        accounts.dropLinks(account);
        activity.write("staff", account, "Switched off the seller account of " + a.name() + ". It cannot sign in any more.");
    }

    public Optional<State> state(long account) {
        return accounts.find(account).filter(a -> seller(a.roles())).map(a -> new State(a.active(), a.password() == null,
                accounts.waitsForLink(account), a.lastIn()));
    }

    private Account sellers(long account) {
        return accounts.find(account).filter(a -> seller(a.roles()))
                .orElseThrow(() -> new NotFound("This seller account does not exist."));
    }
}
