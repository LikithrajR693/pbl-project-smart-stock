package com.smartstock.dashboard;

import com.smartstock.dashboard.DashboardDtos.AlertLevel;
import com.smartstock.dashboard.DashboardDtos.StockAlert;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Decides which products are CRITICAL or LOW, using only recorded stock and recorded sales.
 * No framework dependencies, so it can be tested on its own.
 *
 * This is a simple rule-based version of the original project idea (replenishment priority from
 * stock, sales rate and supplier lead time). The forecasting-based priority in the AI service
 * will refine it later; these rules do not predict anything, they only use facts.
 *
 * Rules, applied to each ACTIVE product in this order:
 *   1. No stock left (quantity <= 0): CRITICAL, but only if the product sold in the window or the
 *      owner set a minimum level for it (otherwise it is probably not stocked at all).
 *   2. The product sells and the stock will run out before a new order could arrive
 *      (quantity < average daily sales x lead time): CRITICAL.
 *   3. A minimum level is set (> 0) and quantity <= minimum: LOW.
 *   Anything else is not listed.
 */
public final class StockAlertClassifier {

    /** Used when a product has neither its own lead time nor a supplier with one. */
    public static final int DEFAULT_LEAD_TIME_DAYS = 1;

    private StockAlertClassifier() {
    }

    /**
     * One product with the facts needed to classify it.
     * unitsSoldInWindow is the total sold in the look-back window (not per day).
     * leadTimeDays may be null (unknown).
     */
    public record ProductStock(
            long productId,
            String name,
            String sku,
            String unit,
            BigDecimal quantity,
            BigDecimal minStockLevel,
            Integer leadTimeDays,
            BigDecimal unitsSoldInWindow) {
    }

    /**
     * All alerts, fully sorted (not limited). Critical: out of stock first, then least days left.
     * Low: the lowest stock compared with its minimum first.
     */
    public record Result(List<StockAlert> critical, List<StockAlert> low) {
    }

    public static Result classify(List<ProductStock> products, int windowDays) {
        if (windowDays < 1) {
            throw new IllegalArgumentException("windowDays must be at least 1");
        }
        BigDecimal days = BigDecimal.valueOf(windowDays);
        List<StockAlert> critical = new ArrayList<>();
        List<StockAlert> low = new ArrayList<>();

        for (ProductStock p : products) {
            BigDecimal qty = p.quantity().max(BigDecimal.ZERO);
            BigDecimal min = p.minStockLevel() == null ? BigDecimal.ZERO : p.minStockLevel();
            int lead = p.leadTimeDays() != null ? p.leadTimeDays() : DEFAULT_LEAD_TIME_DAYS;
            BigDecimal sold = p.unitsSoldInWindow() == null ? BigDecimal.ZERO : p.unitsSoldInWindow();

            BigDecimal avgPrecise = sold.divide(days, 6, RoundingMode.HALF_UP);
            boolean sells = avgPrecise.signum() > 0;
            BigDecimal avgShown = avgPrecise.setScale(2, RoundingMode.HALF_UP);

            // Rule 1: nothing left.
            if (qty.signum() == 0) {
                if (sells || min.signum() > 0) {
                    critical.add(alert(p, qty, min, avgShown, BigDecimal.ZERO.setScale(1), lead,
                            AlertLevel.CRITICAL, "Out of stock"));
                }
                continue;
            }

            // Rule 2: will run out before a new order could be delivered.
            if (sells && qty.compareTo(avgPrecise.multiply(BigDecimal.valueOf(lead))) < 0) {
                BigDecimal daysLeft = qty.divide(avgPrecise, 1, RoundingMode.HALF_UP);
                critical.add(alert(p, qty, min, avgShown, daysLeft, lead, AlertLevel.CRITICAL,
                        "About " + daysLeft.toPlainString() + " days of stock left at the recent sales rate, "
                                + "but delivery takes " + lead + " day" + (lead == 1 ? "" : "s")));
                continue;
            }

            // Rule 3: at or below the owner's minimum level.
            if (min.signum() > 0 && qty.compareTo(min) <= 0) {
                BigDecimal daysLeft = sells ? qty.divide(avgPrecise, 1, RoundingMode.HALF_UP) : null;
                low.add(alert(p, qty, min, avgShown, daysLeft, lead, AlertLevel.LOW,
                        "Stock (" + plain(qty) + ") is at or below the minimum level (" + plain(min) + ")"));
            }
        }

        critical.sort(Comparator
                .comparing((StockAlert a) -> a.daysOfStockLeft() == null ? BigDecimal.valueOf(Long.MAX_VALUE) : a.daysOfStockLeft())
                .thenComparing(StockAlert::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(StockAlert::productId));
        low.sort(Comparator
                .comparing((StockAlert a) -> ratio(a.quantity(), a.minStockLevel()))
                .thenComparing(StockAlert::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(StockAlert::productId));

        return new Result(List.copyOf(critical), List.copyOf(low));
    }

    private static StockAlert alert(ProductStock p, BigDecimal qty, BigDecimal min, BigDecimal avg,
                                    BigDecimal daysLeft, int lead, AlertLevel level, String reason) {
        return new StockAlert(p.productId(), p.name(), p.sku(), p.unit(), qty, min, avg, daysLeft, lead, level, reason);
    }

    /** quantity / minimum; min is always positive for LOW alerts. */
    private static BigDecimal ratio(BigDecimal qty, BigDecimal min) {
        return min.signum() == 0 ? BigDecimal.ZERO : qty.divide(min, 6, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
