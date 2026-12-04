package app.shop.staff;

import java.net.InetAddress;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.Tickets.Ticket;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The two steps of signing in, and what a person can do with their own account. A wrong password or code is counted
 * before it is looked at, and outside of any transaction, so that the count stays.
 */
@Service
class SignIn {

    private static final String WRONG = "This e-mail address and this password do not belong together.";
    private static final String WRONG_CODE = "This code is not right. The app shows a new one every 30 seconds.";
    private static final String OFF = "This account is switched off. An owner of the shop can switch it on again.";
    private static final String LINK_GONE = "This link does not work any more. Please ask an owner of the shop for a new one.";
    private static final String SAMPLE = "owner@sample.invalid";
    private static final int TRIES = 5;
    private static final int TRIES_FROM_ONE_PLACE = 30;
    private static final int TRIES_FOR_ONE_ACCOUNT = 50;
    private static final int LONGEST_NAME = 80;

    private final Accounts accounts;
    private final Attempts attempts;
    private final Passwords passwords;
    private final Tickets tickets;
    private final Vault vault;
    private final ActivityLog activity;
    private final FirstAccount firstAccount;
    private final Settings settings;
    private final TransactionOperations transaction;
    private final ObjectProvider<WithoutPassword> door;
    private final WrongCodes wrongCodes;

    /** OUT: nobody. PHONE: the password was right and the app for the codes comes next. CODE: the password was right. */
    enum Stage { OUT, PHONE, CODE, IN }

    /** "first" while nobody can sign in with a password, "sample" on a laptop, where nobody needs one. */
    record Me(Stage stage, @Nullable String name, @Nullable String email, List<Role> roles, int spares, boolean first,
            boolean sample) {}

    /** "address" is for the app, through the square code. "secret" is the same for typing in by hand. */
    record Phone(String secret, String address) {}

    /** Each of them works once, for the day the phone is lost. They are shown only this one time. */
    record Spares(List<String> codes) {}

    /** "joining" when the person has no password yet; "newPhone" when the link also sets up a new phone. */
    record Invitation(String name, String email, boolean joining, boolean newPhone) {}

    SignIn(Accounts accounts, Attempts attempts, Passwords passwords, Tickets tickets, Vault vault, ActivityLog activity,
            FirstAccount firstAccount, Settings settings, TransactionOperations transaction,
            ObjectProvider<WithoutPassword> door, WrongCodes wrongCodes) {
        this.accounts = accounts;
        this.attempts = attempts;
        this.passwords = passwords;
        this.tickets = tickets;
        this.vault = vault;
        this.activity = activity;
        this.firstAccount = firstAccount;
        this.settings = settings;
        this.transaction = transaction;
        this.door = door;
        this.wrongCodes = wrongCodes;
    }

    Me me(HttpServletRequest request) {
        var ticket = tickets.read(request);
        return me(ticket.orElse(null), ticket.flatMap(this::holder).orElse(null));
    }

    Me signIn(String email, String password, HttpServletRequest request, HttpServletResponse response) {
        var mail = email(email);
        var from = from(request);
        attempts.count("password", "from " + from, TRIES_FROM_ONE_PLACE);
        attempts.count("password", "to " + mail, TRIES_FOR_ONE_ACCOUNT);
        attempts.count("password", "pair " + mail + " " + from, TRIES);
        var account = accounts.find(mail);
        if (!passwords.fits(password, account.map(Account::password).orElse(null))) {
            throw new Refused("password", WRONG);
        }
        var a = account.orElseThrow();
        if (!a.active()) {
            throw new Refused("email", OFF);
        }
        attempts.forget("pair " + mail + " " + from);
        return give(request, response, a, false);
    }

    /**
     * Six digits from the app, or one of the spare codes. Whoever types them knows the password, so the waits after
     * wrong codes grow, and the person and the owners hear of each of them.
     */
    Me code(String code, HttpServletRequest request, HttpServletResponse response) {
        var ticket = tickets.read(request).filter(t -> !t.whole()).orElseThrow(Tickets::signInAgain);
        var a = holder(ticket).orElseThrow(Tickets::signInAgain);
        var locked = a.secret();
        if (locked == null) {
            throw Tickets.signInAgain();
        }
        var key = codes(a);
        var wait = attempts.countGrowing("code", key, TRIES);
        var digits = code.replaceAll("\\s", "");
        boolean spare = !digits.matches("\\d{6}");
        boolean right = spare ? accounts.spend(a.id(), code)
                : Totp.step(vault.open(a.id(), locked), digits, tickets.now()).stream().anyMatch(s -> accounts.use(a.id(), s));
        if (!right) {
            if (wait != null) {
                wrongCodes.tell(a, TRIES, wait);
            }
            throw new Refused("code", WRONG_CODE);
        }
        attempts.forget(key);
        accounts.signedIn(a.id());
        if (spare) {
            int left = a.spares() - 1;
            activity.write(a.person(), "staff", a.id(),
                    "Signed in with a spare code. " + (left == 1 ? "1 is" : left + " are") + " left.", List.of());
        }
        return give(request, response, accounts.find(a.id()).orElseThrow(), true);
    }

    /** Starts setting up the app: after the first password, or for a new phone, which needs the password once more. */
    Phone phone(@Nullable String password, HttpServletRequest request) {
        var ticket = tickets.read(request).orElseThrow(Tickets::signInAgain);
        var a = holder(ticket).orElseThrow(Tickets::signInAgain);
        if (ticket.whole()) {
            checkPassword(a, "password", password == null ? "" : password);
        } else if (a.secret() != null) {
            throw Tickets.signInAgain();
        }
        var secret = Secrets.bytes(Totp.SECRET_BYTES);
        tickets.phone(request, secret);
        var letters = Totp.letters(secret);
        var issuer = encode(settings.shopName() + " admin");
        var address = "otpauth://totp/" + issuer + ":" + encode(a.email()) + "?secret=" + letters + "&issuer=" + issuer
                + "&digits=6&period=30";
        return new Phone(letters.replaceAll("(.{4})(?!$)", "$1 "), address);
    }

    /** The app shows a right code: from now on it is the second step. The spare codes come with it. */
    Spares confirm(String code, HttpServletRequest request, HttpServletResponse response) {
        var ticket = tickets.read(request).orElseThrow(Tickets::signInAgain);
        var a = holder(ticket).orElseThrow(Tickets::signInAgain);
        if (!ticket.whole() && a.secret() != null) {
            throw Tickets.signInAgain();
        }
        var secret = tickets.phone(request)
                .orElseThrow(() -> new Refused("code", "Please show the square code for the app again."));
        attempts.count("code", "phone " + a.id(), TRIES);
        var step = Totp.step(secret, code.replaceAll("\\s", ""), tickets.now());
        if (step.isEmpty()) {
            throw new Refused("code", WRONG_CODE);
        }
        attempts.forget("phone " + a.id());
        var spares = Secrets.spares();
        transaction.executeWithoutResult(x -> {
            accounts.phone(a.id(), vault.lock(a.id(), secret), step.getAsLong(), spares);
            if (!ticket.whole()) {
                accounts.signedIn(a.id());
            }
            activity.write(a.person(), "staff", a.id(), a.secret() == null ? "Set up the app for the codes."
                    : "Moved the codes to a new phone. The old phone and the old spare codes no longer work.", List.of());
        });
        var fresh = accounts.find(a.id()).orElseThrow();
        tickets.give(request, response, new Ticket(a.id(), fresh.stamp(), ticket.whole() ? ticket.since() : tickets.now(), true));
        return new Spares(spares);
    }

    /** The very first account of a shop. The code for it is in the log of the server. */
    Me first(String code, String name, String email, String password, HttpServletRequest request,
            HttpServletResponse response) {
        attempts.count("code", "first " + from(request), TRIES);
        if (!firstAccount.fits(code)) {
            throw new Refused("code", "This code is not right. It is in the log of the server, "
                    + "on the line that begins with \"Nobody can sign in\".");
        }
        var mail = email(email);
        var clean = name(name);
        var hash = passwords.hash("password", password, mail);
        long id = Optional.ofNullable(transaction.execute(x -> {
            accounts.lock();
            if (!accounts.none()) {
                throw new Refused("code", "The shop has its first account already. Please sign in.");
            }
            if (accounts.find(mail).isPresent()) {
                throw new Refused("email", "There is an account with this e-mail address already.");
            }
            long made = accounts.add(clean, mail, Set.of(Role.OWNER));
            accounts.password(made, hash);
            activity.write(new Person(made, clean, Set.of(Role.OWNER)), "staff", made, "Made the first account of the shop.",
                    List.of());
            return made;
        })).orElseThrow();
        firstAccount.used();
        return give(request, response, accounts.find(id).orElseThrow(), false);
    }

    Invitation invitation(String token) {
        var link = accounts.link(token).orElseThrow(() -> new NotFound(LINK_GONE));
        var a = accounts.find(link.account()).filter(Account::active).orElseThrow(() -> new NotFound(LINK_GONE));
        return new Invitation(a.name(), a.email(), a.password() == null, link.newPhone());
    }

    /** A link works once. Who has it chooses a password, and then either types a code or sets up the app. */
    Me accept(String token, String password, HttpServletRequest request, HttpServletResponse response) {
        var link = accounts.link(token).orElseThrow(() -> new NotFound(LINK_GONE));
        var a = accounts.find(link.account()).filter(Account::active).orElseThrow(() -> new NotFound(LINK_GONE));
        var hash = passwords.hash("password", password, a.email());
        transaction.executeWithoutResult(x -> {
            if (!accounts.useLink(token)) {
                throw new NotFound(LINK_GONE);
            }
            accounts.password(a.id(), hash);
            if (link.newPhone()) {
                accounts.phone(a.id(), null, 0, List.of());
            }
            activity.write(a.person(), "staff", a.id(), a.password() == null ? "Chose a password and joined the shop."
                    : link.newPhone() && a.secret() != null
                            ? "Chose a new password with a link. The old phone no longer gives codes."
                            : "Chose a new password with a link.", List.of());
        });
        return give(request, response, accounts.find(a.id()).orElseThrow(), false);
    }

    /** Only on a laptop, and only from the laptop itself: the shop can be tried out without a password. */
    synchronized Me sample(HttpServletRequest request, HttpServletResponse response) {
        if (door.getIfAvailable() == null || !onThisComputer(request)) {
            throw new NotFound("There is no such page.");
        }
        var a = accounts.find(SAMPLE).orElseGet(() -> {
            long id = accounts.add("Sample owner", SAMPLE, Set.of(Role.OWNER));
            return accounts.find(id).orElseThrow();
        });
        if (!a.active()) {
            accounts.active(a.id(), true);
            a = accounts.find(a.id()).orElseThrow();
        }
        accounts.signedIn(a.id());
        return give(request, response, a, true);
    }

    void signOut(HttpServletRequest request, HttpServletResponse response) {
        tickets.end(request, response);
    }

    /** Ends every other sign-in of this account, on all computers. */
    void password(Person person, String now, String next, HttpServletRequest request, HttpServletResponse response) {
        var ticket = tickets.read(request).filter(Ticket::whole).orElseThrow(Tickets::signInAgain);
        var a = accounts.find(person.id()).orElseThrow(Tickets::signInAgain);
        checkPassword(a, "now", now);
        var hash = passwords.hash("next", next, a.email());
        transaction.executeWithoutResult(x -> {
            accounts.password(a.id(), hash);
            activity.write(person, "staff", a.id(), "Changed the password. Every other sign-in of this account ended.",
                    List.of());
        });
        var fresh = accounts.find(a.id()).orElseThrow();
        tickets.give(request, response, new Ticket(a.id(), fresh.stamp(), ticket.since(), true));
    }

    Spares spares(Person person, String password) {
        var a = accounts.find(person.id()).orElseThrow(Tickets::signInAgain);
        checkPassword(a, "password", password);
        if (a.secret() == null) {
            throw new Refused("password", "Please set up the app for the codes first.");
        }
        var codes = Secrets.spares();
        transaction.executeWithoutResult(x -> {
            accounts.spares(a.id(), codes);
            activity.write(person, "staff", a.id(), "Made new spare codes. The old ones no longer work.", List.of());
        });
        return new Spares(codes);
    }

    private Me give(HttpServletRequest request, HttpServletResponse response, Account a, boolean whole) {
        var ticket = new Ticket(a.id(), a.stamp(), tickets.now(), whole);
        tickets.give(request, response, ticket);
        return me(ticket, a);
    }

    private Me me(@Nullable Ticket ticket, @Nullable Account a) {
        boolean first = accounts.none();
        boolean sample = door.getIfAvailable() != null;
        if (ticket == null || a == null) {
            return new Me(Stage.OUT, null, null, List.of(), 0, first, sample);
        }
        var stage = ticket.whole() ? Stage.IN : a.secret() == null ? Stage.PHONE : Stage.CODE;
        return new Me(stage, a.name(), a.email(), a.roles().stream().sorted().toList(), a.spares(), first, sample);
    }

    /**
     * What the tries of codes for an account count under. A new password, a new phone or switching the account off
     * and on again gives the account a new stamp, and so a new count without the waits of before.
     */
    private static String codes(Account a) {
        return "code " + a.id() + " " + a.stamp();
    }

    /** The account of a ticket, while it may still sign in. A new password or phone ends the tickets from before. */
    private Optional<Account> holder(Ticket ticket) {
        return accounts.find(ticket.id()).filter(a -> a.active() && a.stamp().equals(ticket.stamp()));
    }

    private void checkPassword(Account a, String field, String password) {
        attempts.count(field, "password " + a.id(), TRIES);
        if (!passwords.fits(password, a.password())) {
            throw new Refused(field, "This is not the password of your account.");
        }
        attempts.forget("password " + a.id());
    }

    static String email(String text) {
        var mail = text.strip().toLowerCase(Locale.ROOT);
        if (!mail.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new Refused("email", "Please check the e-mail address. It looks like name@example.com.");
        }
        return mail;
    }

    static String name(String text) {
        var name = text.strip().replaceAll("\\s+", " ");
        if (name.isEmpty() || name.length() > LONGEST_NAME) {
            throw new Refused("name", "Please write a name of up to " + LONGEST_NAME + " letters.");
        }
        return name;
    }

    /** Where a try comes from. The homes and offices of IPv6 share the first half of their addresses. */
    private static String from(HttpServletRequest request) {
        var address = request.getRemoteAddr();
        try {
            var bytes = InetAddress.getByName(address).getAddress();
            if (bytes.length == 16) {
                return HexFormat.of().formatHex(bytes, 0, 8) + "/64";
            }
        } catch (UnknownHostException e) {
            // then the address as it came
        }
        return address;
    }

    /** A website that pretends to be localhost still carries its own name in the Host header. */
    private static boolean onThisComputer(HttpServletRequest request) {
        var host = request.getHeader(HttpHeaders.HOST);
        return host != null && host.matches("(localhost|127\\.0\\.0\\.1|\\[::1\\])(:\\d+)?");
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
