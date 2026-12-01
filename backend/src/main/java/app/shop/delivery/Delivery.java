package app.shop.delivery;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.regex.Pattern;

import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.settings.Settings;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Where we deliver, what it costs and on which day it arrives. */
@Service
public class Delivery {

    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern PIN = Pattern.compile("[1-9][0-9]{5}");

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
        return find(pin).orElseGet(() -> new Area(pin, "India", 0));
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
                select place, extra_days from pin_area
                where :pin like prefix || '%'
                order by length(prefix) desc limit 1
                """)
                .param("pin", pin)
                .query((rs, i) -> new Area(pin, rs.getString("place"), rs.getInt("extra_days")))
                .optional();
    }
}
