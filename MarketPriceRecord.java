package com.smartstock.market;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * One wholesale market price observation, as read from a source (official API, uploaded CSV
 * or manual entry). No framework dependencies.
 *
 * Every instance is VALID by construction: the constructor trims and cleans the text fields
 * and rejects anything the database would also reject, so bad rows are caught (and counted
 * as rejected) before they get near the database. These rules mirror the CHECK constraints
 * of the market_prices table.
 *
 * Prices are kept exactly as the source reports them, in the stated unit.
 * The official AGMARKNET data is Rupees per QUINTAL (1 quintal = 100 kg).
 */
public record MarketPriceRecord(
        String commodity,
        String variety,
        String grade,
        String state,
        String district,
        String market,
        LocalDate observationDate,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        BigDecimal modalPrice,
        PriceUnit unit) {

    /** Must match market_prices.unit in the database. */
    public enum PriceUnit { QUINTAL, KG, TONNE }

    /** Raised when a row is not acceptable. The message is safe to show to users. */
    public static final class InvalidPriceRecordException extends IllegalArgumentException {
        public InvalidPriceRecordException(String message) {
            super(message);
        }
    }

    /** Official data starts in 2001; nothing earlier is plausible. */
    public static final LocalDate EARLIEST_DATE = LocalDate.of(2000, 1, 1);

    /** Sanity ceiling per unit price (1 crore rupees). Catches column mix-ups and typos. */
    public static final BigDecimal MAX_PRICE = new BigDecimal("10000000.00");

    private static final int MAX_COMMODITY = 80;
    private static final int MAX_VARIETY = 80;
    private static final int MAX_GRADE = 40;
    private static final int MAX_STATE = 60;
    private static final int MAX_DISTRICT = 80;
    private static final int MAX_MARKET = 120;

    public MarketPriceRecord {
        commodity = required(commodity, "commodity", MAX_COMMODITY);
        variety = optional(variety, "variety", MAX_VARIETY);
        grade = optional(grade, "grade", MAX_GRADE);
        state = required(state, "state", MAX_STATE);
        district = optional(district, "district", MAX_DISTRICT);
        market = required(market, "market", MAX_MARKET);

        if (observationDate == null) {
            throw new InvalidPriceRecordException("The date is missing");
        }
        if (observationDate.isBefore(EARLIEST_DATE)) {
            throw new InvalidPriceRecordException("The date is too old");
        }
        // One day of slack: India is ahead of UTC, so its "today" can be tomorrow in UTC.
        if (observationDate.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) {
            throw new InvalidPriceRecordException("The date is in the future");
        }

        minPrice = price(minPrice, "minimum price");
        maxPrice = price(maxPrice, "maximum price");
        modalPrice = price(modalPrice, "modal price");
        if (minPrice.compareTo(maxPrice) > 0) {
            throw new InvalidPriceRecordException("The minimum price is higher than the maximum price");
        }
        if (modalPrice.compareTo(minPrice) < 0 || modalPrice.compareTo(maxPrice) > 0) {
            throw new InvalidPriceRecordException("The modal price is outside the minimum-maximum range");
        }
        if (unit == null) {
            throw new InvalidPriceRecordException("The unit is missing");
        }
    }

    /**
     * Identifies the same observation across imports: place, product, grade and day,
     * ignoring letter case. Used to spot duplicates inside one file.
     */
    public String naturalKey() {
        return String.join("|", state, district, market, commodity, variety, grade, observationDate.toString())
                .toLowerCase(Locale.ROOT);
    }

    // ----------------------------------------------------------------- helpers

    private static String required(String value, String field, int maxLength) {
        String cleaned = clean(value);
        if (cleaned.isEmpty()) {
            throw new InvalidPriceRecordException("The " + field + " is missing");
        }
        return checkLength(cleaned, field, maxLength);
    }

    private static String optional(String value, String field, int maxLength) {
        return checkLength(clean(value), field, maxLength);
    }

    /** Trims, collapses runs of white space, and rejects control characters. */
    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        String collapsed = value.strip().replaceAll("\\s+", " ");
        for (int i = 0; i < collapsed.length(); i++) {
            if (Character.isISOControl(collapsed.charAt(i))) {
                throw new InvalidPriceRecordException("A text value contains an invalid character");
            }
        }
        return collapsed;
    }

    private static String checkLength(String value, String field, int maxLength) {
        if (value.length() > maxLength) {
            throw new InvalidPriceRecordException("The " + field + " is too long (maximum " + maxLength + " characters)");
        }
        return value;
    }

    private static BigDecimal price(BigDecimal value, String field) {
        if (value == null) {
            throw new InvalidPriceRecordException("The " + field + " is missing");
        }
        BigDecimal scaled = value.setScale(2, RoundingMode.HALF_UP);
        if (scaled.signum() <= 0) {
            throw new InvalidPriceRecordException("The " + field + " must be greater than zero");
        }
        if (scaled.compareTo(MAX_PRICE) > 0) {
            throw new InvalidPriceRecordException("The " + field + " is unrealistically high");
        }
        return scaled;
    }
}
