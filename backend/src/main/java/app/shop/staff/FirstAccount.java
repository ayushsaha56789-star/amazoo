package app.shop.staff;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Two doors that only open with something written into the server's own log, which only the people who run the server
 * can read: the first account of a new shop, and a new link for an owner who can no longer sign in.
 */
@Component
class FirstAccount implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FirstAccount.class);

    private final Accounts accounts;
    private final ActivityLog activity;
    private final StaffProperties properties;
    private final TransactionOperations transaction;
    private volatile @Nullable String hash;

    FirstAccount(Accounts accounts, ActivityLog activity, StaffProperties properties, TransactionOperations transaction) {
        this.accounts = accounts;
        this.activity = activity;
        this.properties = properties;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (accounts.none()) {
            log.warn("Nobody can sign in to the admin website yet. To make the first account, open it and type this code: {}",
                    code());
        }
        var named = properties.rescue().strip().toLowerCase(Locale.ROOT);
        if (named.isEmpty()) {
            accounts.rescuedNobody();
        } else {
            rescue(named);
        }
    }

    /** A new code for the first account. The one before stops working. */
    String code() {
        var code = Secrets.code();
        hash = Secrets.hashOfCode(code);
        return code;
    }

    boolean fits(String code) {
        var h = hash;
        return h != null && MessageDigest.isEqual(h.getBytes(StandardCharsets.US_ASCII),
                Secrets.hashOfCode(code).getBytes(StandardCharsets.US_ASCII));
    }

    void used() {
        hash = null;
    }

    /**
     * For an owner who lost both password and phone: a link into the log of the server, once while SHOP_STAFF_RESCUE
     * names them, so that a setting nobody took away does not write a new one at every start. Empty when nobody fits.
     * An account that is switched off stays so: one owner can always sign in, and may switch it on.
     */
    Optional<String> rescue(String email) {
        var account = accounts.find(email).filter(a -> a.roles().contains(Role.OWNER));
        if (account.isEmpty()) {
            log.error("SHOP_STAFF_RESCUE names {}, but no owner of the shop has this e-mail address", email);
            return Optional.empty();
        }
        var a = account.get();
        if (!a.active()) {
            log.error("SHOP_STAFF_RESCUE names {}, but this account is switched off. An owner who can sign in can "
                    + "switch it on again on the Staff page of the admin, and make a new link there.", email);
            return Optional.empty();
        }
        var token = transaction.execute(t -> {
            if (!accounts.rescued(a.id())) {
                return null;
            }
            activity.write(null, "staff", a.id(), "Made a new link for " + a.name()
                    + " to choose a password and set up a phone, because SHOP_STAFF_RESCUE named them.", List.of());
            return accounts.link(a.id(), true);
        });
        if (token == null) {
            log.warn("SHOP_STAFF_RESCUE still names {}, who got a link at an earlier start, so no new one was made. "
                    + "Please take SHOP_STAFF_RESCUE away. For another link, start the server once without it, and "
                    + "then with it.", email);
            return Optional.empty();
        }
        log.warn("A new link for {}: add /invitation#{} to the address of the admin website. It works once, for {} days. "
                + "Then take SHOP_STAFF_RESCUE away again.", email, token, Accounts.LINK.toDays());
        return Optional.of(token);
    }
}
