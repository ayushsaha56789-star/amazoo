package app.shop.customer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import app.shop.staff.ServerSecrets;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Where a request came from, as the shop keeps it: never the address itself, only hashes made with a secret of the
 * server, which cannot be turned back into addresses and are the same after every start. A home or an office is one
 * network; the networks a provider hands out next to it are also counted together, so that hopping from one to the
 * next does not get past a limit.
 */
@Service
public class Networks {

    /**
     * The network of a request ("asker"), the networks around it ("wide"), and whether it is the laptop that runs the
     * shop, which asks from itself as often as its tests need.
     */
    public record Network(String asker, String wide, boolean laptop) {}

    private static final Pattern GROUP = Pattern.compile("[0-9a-f]{1,4}");
    private static final Pattern NUMBER = Pattern.compile("0|[1-9][0-9]{0,2}");

    private final String pepper;
    private final boolean unlimited;

    Networks(ServerSecrets secrets, @Value("${shop.laptop.unlimited:false}") boolean unlimited) {
        this.pepper = secrets.secret("networks");
        this.unlimited = unlimited;
    }

    /** "address" is where a request came from, as the server in front of the shop said it. */
    public Network of(String address) {
        return new Network(hash(network(address)), hash(wide(address)), unlimited && loopback(address));
    }

    private String hash(String network) {
        return Tokens.hash(pepper + ":" + network);
    }

    /**
     * The network of an address. With IPv4 that is the address; with IPv6 a home or an office has many addresses that
     * share their first half, so it is that half. Read by hand, as a lookup could ask the internet about the address.
     */
    static String network(String address) {
        var a = plain(address);
        var v4 = v4(a);
        if (v4 != null) {
            return v4;
        }
        var groups = groups(a);
        return groups == null ? a : String.join(":", groups.subList(0, 4)) + "::/64";
    }

    /**
     * The networks around an address, as providers hand them out: the IPv4 addresses that share their first three
     * numbers, or the IPv6 networks that share their first three groups. What is no address stays as it is.
     */
    static String wide(String address) {
        var a = plain(address);
        var v4 = v4(a);
        if (v4 != null) {
            var n = numbers(v4);
            return n == null ? v4 : n[0] + "." + n[1] + "." + n[2] + ".0/24";
        }
        var groups = groups(a);
        return groups == null ? a : String.join(":", groups.subList(0, 3)) + "::/48";
    }

    /**
     * Whether a request came from inside the shop's own server: from the server itself or the laptop (127.0.0.0/8,
     * ::1), or from a private network of its parts (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, fc00::/7), such as the
     * server that makes the pages. A browser never has such an address here: the server in front of the shop says the
     * address of each. Read by hand, as a lookup could ask the internet about the address.
     */
    public static boolean inside(String address) {
        var a = plain(address);
        var v4 = v4(a);
        if (v4 != null) {
            var n = numbers(v4);
            return n != null && (n[0] == 127 || n[0] == 10 || n[0] == 172 && (n[1] & 0xf0) == 16
                    || n[0] == 192 && n[1] == 168);
        }
        var groups = groups(a);
        return groups != null && ((Integer.parseInt(groups.getFirst(), 16) & 0xfe00) == 0xfc00
                || String.join(":", groups).equals("0:0:0:0:0:0:0:1"));
    }

    static boolean loopback(String address) {
        var a = address.strip().toLowerCase(Locale.ROOT);
        return a.startsWith("127.") || a.equals("::1") || a.equals("[::1]") || a.equals("0:0:0:0:0:0:0:1")
                || a.startsWith("::ffff:127.");
    }

    /** The address without what may be around it: spaces, capitals, brackets, and the zone of an IPv6 address. */
    private static String plain(String address) {
        var a = address.strip().toLowerCase(Locale.ROOT);
        if (a.startsWith("[") && a.endsWith("]")) {
            a = a.substring(1, a.length() - 1);
        }
        int zone = a.indexOf('%');
        return zone < 0 ? a : a.substring(0, zone);
    }

    /** The IPv4 address, also one written as IPv6 such as ::ffff:203.0.113.7; null for an IPv6 address. */
    private static @Nullable String v4(String a) {
        if (a.indexOf(':') < 0) {
            return a;
        }
        var end = a.substring(a.lastIndexOf(':') + 1);
        return end.contains(".") ? end : null;
    }

    /** The four numbers of an IPv4 address, written as people write them; null when it is none. */
    private static int @Nullable [] numbers(String v4) {
        var parts = v4.split("\\.", -1);
        if (parts.length != 4) {
            return null;
        }
        var numbers = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!NUMBER.matcher(parts[i]).matches() || Integer.parseInt(parts[i]) > 255) {
                return null;
            }
            numbers[i] = Integer.parseInt(parts[i]);
        }
        return numbers;
    }

    /** The eight groups of an IPv6 address, without the zeros in front; null when it is no IPv6 address. */
    private static @Nullable List<String> groups(String a) {
        var halves = a.split("::", -1);
        if (halves.length > 2) {
            return null;
        }
        var groups = new ArrayList<String>(parts(halves[0]));
        var rest = halves.length == 2 ? parts(halves[1]) : List.<String>of();
        int missing = 8 - groups.size() - rest.size();
        if (halves.length == 2 ? missing < 1 : missing != 0) {
            return null;
        }
        for (int i = 0; i < missing; i++) {
            groups.add("0");
        }
        groups.addAll(rest);
        var plain = new ArrayList<String>();
        for (var g : groups) {
            if (!GROUP.matcher(g).matches()) {
                return null;
            }
            plain.add(Integer.toHexString(Integer.parseInt(g, 16)));
        }
        return plain;
    }

    private static List<String> parts(String half) {
        return half.isEmpty() ? List.of() : List.of(half.split(":", -1));
    }
}
