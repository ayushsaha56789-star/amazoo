package app.shop.price;

import java.math.BigDecimal;

/** The price at your door: the items with their tax, the delivery, and what a person really pays. */
public record DoorPrice(BigDecimal items, BigDecimal delivery, BigDecimal door) {}
