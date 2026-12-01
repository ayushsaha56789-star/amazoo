package app.shop.price;

import java.math.BigDecimal;
import java.time.LocalDate;

/** From this day on, the price was this. */
public record PastPrice(LocalDate from, BigDecimal amount) {}
