package app.shop.backoffice;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Owners only: where the shop delivers. An area is the first digits of PIN codes, the place they are in, and the
 * working days a parcel takes there on top of the product's own; the longest start that fits a PIN code counts. A PIN
 * code that fits none is not delivered to. Every answer is the whole list.
 */
@RestController
@RequestMapping("/api/admin/delivery-areas")
class DeliveryAreaController {

    /** PIN codes that start with "prefix" are in "place", and a parcel takes "extraDays" more working days there. */
    record DeliveryAreaRow(String prefix, String place, int extraDays) {}

    /**
     * The areas, in the order of their digits, so that 5 comes before 560 and 560 before 6. "missing" are the regions of
     * India that "Deliver to all of India" adds: those that are not in the list yet.
     */
    record DeliveryAreas(List<DeliveryAreaRow> areas, List<DeliveryAreaRow> missing) {}

    record NewDeliveryArea(
            @NotNull(message = DeliveryAreaDesk.PREFIX) String prefix,
            @NotNull(message = DeliveryAreaDesk.PLACE) String place,
            @Min(value = 0, message = DeliveryAreaDesk.DAYS) @Max(value = 30, message = DeliveryAreaDesk.DAYS) int extraDays) {}

    record DeliveryAreaText(
            @NotNull(message = DeliveryAreaDesk.PLACE) String place,
            @Min(value = 0, message = DeliveryAreaDesk.DAYS) @Max(value = 30, message = DeliveryAreaDesk.DAYS) int extraDays) {}

    /** The first digits of the regions to add, as the page listed them under "missing". */
    record RegionsText(@NotEmpty(message = DeliveryAreaDesk.REGIONS) List<@NotNull String> regions) {}

    private final DeliveryAreaDesk desk;

    DeliveryAreaController(DeliveryAreaDesk desk) {
        this.desk = desk;
    }

    @GetMapping
    DeliveryAreas list() {
        return desk.list();
    }

    @PostMapping
    DeliveryAreas add(@Valid @RequestBody NewDeliveryArea area) {
        return desk.add(area.prefix(), area.place(), area.extraDays());
    }

    /** The place and the days: the first digits stay. */
    @PutMapping("/{prefix}")
    DeliveryAreas change(@PathVariable String prefix, @Valid @RequestBody DeliveryAreaText text) {
        return desk.change(prefix, text.place(), text.extraDays());
    }

    @DeleteMapping("/{prefix}")
    DeliveryAreas remove(@PathVariable String prefix) {
        return desk.remove(prefix);
    }

    /** "Deliver to all of India": the regions that are still missing are added, and nothing else changes. */
    @PostMapping("/regions")
    DeliveryAreas addRegions(@Valid @RequestBody RegionsText text) {
        return desk.addRegions(text.regions());
    }
}
