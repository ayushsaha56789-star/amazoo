package app.shop.storefront;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import app.shop.customer.Networks;

/**
 * Counts what comes in an hour from each network, from the networks around it, and from all, to say when one more is
 * too many; a new hour starts from nothing. Only hashes of the networks of this hour are held, in memory (see
 * {@link Networks}), and no more of them than may come in the hour. The laptop that runs the shop is not counted.
 */
final class PerNetwork {

    private final Networks networks;
    private final Clock clock;
    private final int fromOne;
    private final int fromAround;
    private final int inAll;

    private long hour = Long.MIN_VALUE;
    private int all;
    private final Map<String, Integer> here = new HashMap<>();
    private final Map<String, Integer> around = new HashMap<>();

    /** At most "fromOne" in an hour from one network, "fromAround" from the networks around it, "inAll" from all. */
    PerNetwork(Networks networks, Clock clock, int fromOne, int fromAround, int inAll) {
        this.networks = networks;
        this.clock = clock;
        this.fromOne = fromOne;
        this.fromAround = fromAround;
        this.inAll = inAll;
    }

    /** Whether one more from where "address" is would be too many in this hour; one that is not, is counted. */
    boolean tooMany(String address) {
        var from = networks.of(address);
        if (from.laptop()) {
            return false;
        }
        long now = clock.instant().getEpochSecond() / 3600;
        synchronized (this) {
            if (now != hour) {
                hour = now;
                all = 0;
                here.clear();
                around.clear();
            }
            if (all >= inAll || here.getOrDefault(from.asker(), 0) >= fromOne
                    || around.getOrDefault(from.wide(), 0) >= fromAround) {
                return true;
            }
            all++;
            here.merge(from.asker(), 1, Integer::sum);
            around.merge(from.wide(), 1, Integer::sum);
            return false;
        }
    }

    /** Whether one more from where "address" is would be too many in this hour, without counting it. */
    boolean full(String address) {
        var from = networks.of(address);
        if (from.laptop()) {
            return false;
        }
        long now = clock.instant().getEpochSecond() / 3600;
        synchronized (this) {
            return now == hour && (all >= inAll || here.getOrDefault(from.asker(), 0) >= fromOne
                    || around.getOrDefault(from.wide(), 0) >= fromAround);
        }
    }
}
