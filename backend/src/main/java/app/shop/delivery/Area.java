package app.shop.delivery;

/**
 * A place we deliver to, as found for one PIN code. "town" says that the place is a town or a district, found by 3 or
 * more first digits of the PIN code: a whole region, such as "South India", is not the town of an address.
 */
public record Area(String pin, String place, int extraDays, boolean town) {}
