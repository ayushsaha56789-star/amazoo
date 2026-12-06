package app.shop.backoffice;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import app.shop.backoffice.DeliveryAreaController.DeliveryAreaRow;
import app.shop.backoffice.DeliveryAreaController.DeliveryAreas;
import app.shop.delivery.Delivery;
import app.shop.delivery.Delivery.PinArea;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where the shop delivers, as owners set it on the admin website. Every change answers with the whole list, as the
 * page shows it, and is in the log.
 */
@Service
class DeliveryAreaDesk {

    static final String PREFIX = "Write the first 1 to 6 digits of the PIN codes, such as 560 for Bengaluru.";
    static final String PLACE = "Please write the place, such as Bengaluru.";
    static final String DAYS = "The extra days are a whole number from 0 to 30.";
    static final String REGIONS = "Only the regions 1 to 8 of India can be added at once.";

    private static final String SUBJECT = "delivery area";
    private static final String GONE = "This area is not in the list any more.";
    private static final int LONGEST_PLACE = 40;
    private static final Pattern START = Pattern.compile("[1-9][0-9]{0,5}");

    private final Delivery delivery;
    private final ActivityLog log;

    DeliveryAreaDesk(Delivery delivery, ActivityLog log) {
        this.delivery = delivery;
        this.log = log;
    }

    DeliveryAreas list() {
        var areas = delivery.areas();
        var there = areas.stream().map(PinArea::prefix).collect(Collectors.toSet());
        return new DeliveryAreas(rows(areas),
                rows(Delivery.REGIONS.stream().filter(r -> !there.contains(r.prefix())).toList()));
    }

    @Transactional
    DeliveryAreas add(String prefix, String place, int extraDays) {
        var start = start(prefix);
        var name = place(place);
        checkDays(extraDays);
        if (!delivery.deliverToIfNew(start, name, extraDays)) {
            var there = delivery.pinArea(start).map(PinArea::place).orElse(name);
            throw new Refused("prefix",
                    "PIN codes that start with " + start + " are in the list already, as " + there + ": change that one.");
        }
        added(new PinArea(start, name, extraDays));
        return list();
    }

    /** The first digits stay: for others, remove the area and add it again. */
    @Transactional
    DeliveryAreas change(String prefix, String place, int extraDays) {
        var before = known(prefix);
        var name = place(place);
        checkDays(extraDays);
        if (!delivery.changeArea(before.prefix(), name, extraDays)) {
            throw new NotFound(GONE);
        }
        var changes = new ArrayList<Change>();
        if (!before.place().equals(name)) {
            changes.add(new Change("Place", before.place(), name));
        }
        if (before.extraDays() != extraDays) {
            changes.add(new Change("Extra days", Integer.toString(before.extraDays()), Integer.toString(extraDays)));
        }
        if (!changes.isEmpty()) {
            log.write(SUBJECT, id(before.prefix()),
                    "Changed the delivery area of PIN codes that start with " + before.prefix() + ".", changes);
        }
        return list();
    }

    @Transactional
    DeliveryAreas remove(String prefix) {
        var before = known(prefix);
        if (!delivery.stopDelivering(before.prefix())) {
            throw new NotFound(GONE);
        }
        log.write(SUBJECT, id(before.prefix()), "Removed the delivery area “" + before.place()
                + "”: PIN codes that start with " + before.prefix() + ".");
        return list();
    }

    /**
     * "Deliver to all of India": adds those of these regions that are still missing, each with its own line in the log.
     * Areas that are there already stay as they are, also a region the owner changed: so pressing twice adds nothing.
     */
    @Transactional
    DeliveryAreas addRegions(List<String> prefixes) {
        var wanted = new LinkedHashSet<PinArea>();
        for (var prefix : prefixes) {
            wanted.add(region(prefix.strip()).orElseThrow(() -> new Refused("regions", REGIONS)));
        }
        for (var region : Delivery.REGIONS) {
            if (wanted.contains(region) && delivery.deliverToIfNew(region.prefix(), region.place(), region.extraDays())) {
                added(region);
            }
        }
        return list();
    }

    private void added(PinArea area) {
        log.write(SUBJECT, id(area.prefix()), "Added the delivery area “" + area.place() + "”: PIN codes that start with "
                + area.prefix() + ", with " + days(area.extraDays()) + ".");
    }

    /** The area of exactly these first digits, or "not in the list any more": the page showed it a moment ago. */
    private PinArea known(String prefix) {
        return Optional.of(prefix).filter(p -> START.matcher(p).matches()).flatMap(delivery::pinArea)
                .orElseThrow(() -> new NotFound(GONE));
    }

    private static Optional<PinArea> region(String prefix) {
        return Delivery.REGIONS.stream().filter(r -> r.prefix().equals(prefix)).findFirst();
    }

    /** The first digits of PIN codes as an owner typed them, spaces left out. */
    private static String start(String typed) {
        var digits = typed.replaceAll("\\s+", "");
        if (!START.matcher(digits).matches()) {
            throw new Refused("prefix", PREFIX);
        }
        if (digits.startsWith("9")) {
            throw new Refused("prefix", "PIN codes that start with 9 are of the Army Postal Service, which couriers do not reach.");
        }
        return digits;
    }

    /** The place as people read it: invisible letters and extra spaces left out. */
    private static String place(String typed) {
        var plain = typed.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
        if (plain.isEmpty()) {
            throw new Refused("place", PLACE);
        }
        if (plain.length() > LONGEST_PLACE) {
            throw new Refused("place", "A place has at most " + LONGEST_PLACE + " letters.");
        }
        return plain;
    }

    private static void checkDays(int extraDays) {
        if (extraDays < 0 || extraDays > 30) {
            throw new Refused("extraDays", DAYS);
        }
    }

    /** "no extra days", "1 extra working day", "3 extra working days". */
    private static String days(int extraDays) {
        return extraDays == 0 ? "no extra days" : extraDays + " extra working day" + (extraDays == 1 ? "" : "s");
    }

    /** The log knows things by a number: an area by its digits, so 560 is Bengaluru and 5 the south. */
    private static long id(String prefix) {
        return Long.parseLong(prefix);
    }

    private static List<DeliveryAreaRow> rows(List<PinArea> areas) {
        return areas.stream().map(a -> new DeliveryAreaRow(a.prefix(), a.place(), a.extraDays())).toList();
    }
}
