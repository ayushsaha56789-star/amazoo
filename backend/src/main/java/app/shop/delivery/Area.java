package app.shop.delivery;

/** A place we deliver to, as found for one PIN code. */
public record Area(String pin, String place, int extraDays) {}
