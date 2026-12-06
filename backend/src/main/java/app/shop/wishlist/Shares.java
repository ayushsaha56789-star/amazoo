package app.shop.wishlist;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Wishlists that their owners share. A link with a long random token shows the things on a list, at today's prices, to
 * whoever has it, and never who made it. Only an account shares its list: the list of a guest joins the account's when
 * the guest signs in. Stopping ends the link for good, and sharing again makes a new one; deleting the account deletes
 * the wishlist, and its link with it.
 */
@Service
public class Shares {

    /** How many letters the name of a shared list has at most. */
    public static final int LONGEST_TITLE = 40;

    /**
     * A shared list: whose it is, the token of its link, the name it shows ("" for none), and since when it is shared.
     */
    public record Share(UUID owner, String token, String title, Instant since) {}

    private static final RowMapper<Share> SHARE = (rs, n) -> new Share(rs.getObject("owner", UUID.class),
            rs.getString("token"), rs.getString("title"), rs.getTimestamp("made_at").toInstant());
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{22}");
    private static final Pattern UNSEEN = Pattern.compile("[\\p{Cc}\\p{Z}\\u202A-\\u202E\\u2066-\\u2069\\s]+");
    /** A web or email address, as people write them. */
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)(://|www\\.|@|\\.(com|in|net|org|co|io|me|info|biz|xyz|app|shop|store|link|ly)\\b)");
    /** A phone number: 9 digits or more, also with a space, a dot or a dash between them. A date has fewer. */
    private static final Pattern PHONE = Pattern.compile("\\p{Nd}(?:[ .-]?\\p{Nd}){8,}");

    private final JdbcClient jdbc;

    Shares(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The shared list of an owner. Empty while their list is not shared. */
    public Optional<Share> of(UUID owner) {
        return jdbc.sql("select owner, token, title, made_at from wishlist_share where owner = :o").param("o", owner)
                .query(SHARE).optional();
    }

    /** The list a link shows. Empty for a link that was never made, or that was stopped. */
    public Optional<Share> byToken(String token) {
        if (!TOKEN.matcher(token).matches()) {
            return Optional.empty();
        }
        return jdbc.sql("select owner, token, title, made_at from wishlist_share where token = :t").param("t", token)
                .query(SHARE).optional();
    }

    /**
     * Shares the wishlist of an owner under a name, which may be empty, or gives a shared list a new name: its link
     * stays the same. Everybody with the link sees the name, so it has no web or email address and no phone number.
     */
    @Transactional
    public Share share(UUID owner, @Nullable String title) {
        var name = title(title);
        jdbc.sql("insert into wishlist (owner) values (:o) on conflict do nothing").param("o", owner).update();
        jdbc.sql("""
                insert into wishlist_share (owner, token, title) values (:o, :token, :title)
                on conflict (owner) do update set title = excluded.title
                """)
                .param("o", owner).param("token", token()).param("title", name).update();
        return of(owner).orElseThrow();
    }

    /** Stops sharing: the link shows nothing any more, also once the list is shared again. */
    public void stop(UUID owner) {
        jdbc.sql("delete from wishlist_share where owner = :o").param("o", owner).update();
    }

    /** The name of a list on one line, as everybody with the link would see it. */
    static String title(@Nullable String title) {
        var line = title == null ? "" : UNSEEN.matcher(title).replaceAll(" ").strip();
        if (line.length() > LONGEST_TITLE) {
            throw new Refused("title", "A name has at most " + LONGEST_TITLE + " letters.");
        }
        if (ADDRESS.matcher(line).find()) {
            throw new Refused("title", "Please leave web and email addresses out of the name: everybody with the link"
                    + " sees it.");
        }
        if (PHONE.matcher(line).find()) {
            throw new Refused("title", "Please leave phone numbers out of the name: everybody with the link sees it.");
        }
        return line;
    }

    /** 16 random bytes, written with letters, digits, "-" and "_", as a web address can have them. */
    private static String token() {
        var bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
