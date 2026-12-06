package app.shop.delivery;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Where we deliver, what it costs and on which day it arrives. */
@Service
public class Delivery {

    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern PIN = Pattern.compile("[1-9][0-9]{5}");

    /** An area as an owner set it: PIN codes that start with "prefix" are in "place", "extraDays" further away. */
    public record PinArea(String prefix, String place, int extraDays) {}

    /**
     * The regions of India, by the first digit of their PIN codes as India Post counts them, with the working days a
     * courier usually takes there on top: what "Deliver to all of India" adds. 9 is the Army Postal Service, which
     * couriers do not reach.
     */
    public static final List<PinArea> REGIONS = List.of(
            new PinArea("1", "North India", 3),
            new PinArea("2", "North India", 3),
            new PinArea("3", "West India", 3),
            new PinArea("4", "West and Central India", 3),
            new PinArea("5", "South India", 3),
            new PinArea("6", "South India", 3),
            new PinArea("7", "East and North-East India", 5),
            new PinArea("8", "East India", 3));

    private static final RowMapper<PinArea> PIN_AREA = (rs, i) -> new PinArea(rs.getString("prefix"),
            rs.getString("place"), rs.getInt("extra_days"));

    private final JdbcClient jdbc;
    private final Settings settings;
    private final Clock clock;

    Delivery(JdbcClient jdbc, Settings settings, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.clock = clock;
    }

    /** The area of a PIN code a person typed. */
    public Area area(String pin) {
        if (!PIN.matcher(pin).matches()) {
            throw new Refused("pin", "A PIN code has 6 digits.");
        }
        return find(pin).orElseThrow(() -> new NotFound("We do not deliver to " + pin + " yet."));
    }

    /** The area shown before a shopper has typed a PIN code. */
    public Area home() {
        var pin = settings.homePin();
        return find(pin).orElseGet(() -> new Area(pin, "India", 0, false));
    }

    /** For pages that must never fail because of an old or unknown PIN code. */
    public Area areaOrHome(@Nullable String pin) {
        return Optional.ofNullable(pin).filter(p -> PIN.matcher(p).matches()).flatMap(this::find).orElseGet(this::home);
    }

    /** Adds an area we deliver to, or changes it. */
    @Transactional
    public void deliverTo(String prefix, String place, int extraDays) {
        jdbc.sql("""
                insert into pin_area (prefix, place, extra_days) values (:prefix, :place, :extra)
                on conflict (prefix) do update set place = excluded.place, extra_days = excluded.extra_days
                """)
                .param("prefix", prefix).param("place", place).param("extra", extraDays).update();
    }

    /** Every area we deliver to, in the order of their digits: 5 comes before 560, and 560 before 6. */
    public List<PinArea> areas() {
        return jdbc.sql("select prefix, place, extra_days from pin_area order by prefix collate \"C\"").query(PIN_AREA)
                .list();
    }

    /** The area of exactly these first digits. */
    public Optional<PinArea> pinArea(String prefix) {
        return jdbc.sql("select prefix, place, extra_days from pin_area where prefix = :prefix").param("prefix", prefix)
                .query(PIN_AREA).optional();
    }

    /** Adds an area, unless there is one of these first digits already. True when it was added. */
    @Transactional
    public boolean deliverToIfNew(String prefix, String place, int extraDays) {
        return jdbc.sql("""
                insert into pin_area (prefix, place, extra_days) values (:prefix, :place, :extra)
                on conflict (prefix) do nothing
                """)
                .param("prefix", prefix).param("place", place).param("extra", extraDays).update() == 1;
    }

    /** Changes the place and the days of an area. False when there is none of exactly these first digits. */
    @Transactional
    public boolean changeArea(String prefix, String place, int extraDays) {
        return jdbc.sql("update pin_area set place = :place, extra_days = :extra where prefix = :prefix")
                .param("prefix", prefix).param("place", place).param("extra", extraDays).update() == 1;
    }

    /**
     * No more delivery to the PIN codes that start with these digits, unless a shorter start still fits them. False when
     * there was no area of exactly these digits.
     */
    @Transactional
    public boolean stopDelivering(String prefix) {
        return jdbc.sql("delete from pin_area where prefix = :prefix").param("prefix", prefix).update() == 1;
    }

    /** Nothing to pay from the free amount on, and nothing for an empty cart. */
    public BigDecimal charge(BigDecimal items) {
        boolean free = items.signum() == 0 || items.compareTo(settings.freeDeliveryFrom()) >= 0;
        return free ? BigDecimal.ZERO.setScale(2) : settings.deliveryCharge();
    }

    /** The day it arrives: working days from today, Sundays left out. */
    public LocalDate arrives(Area area, int dispatchDays) {
        var day = LocalDate.now(clock.withZone(INDIA));
        for (int left = dispatchDays + area.extraDays(); left > 0;) {
            day = day.plusDays(1);
            if (day.getDayOfWeek() != DayOfWeek.SUNDAY) {
                left--;
            }
        }
        return day;
    }

    private Optional<Area> find(String pin) {
        return jdbc.sql("""
                select place, extra_days, length(prefix) >= 3 as town from pin_area
                where :pin like prefix || '%'
                order by length(prefix) desc limit 1
                """)
                .param("pin", pin)
                .query((rs, i) -> new Area(pin, rs.getString("place"), rs.getInt("extra_days"), rs.getBoolean("town")))
                .optional();
    }
}
