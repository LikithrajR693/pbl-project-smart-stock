package com.smartstock.dashboard;

import com.smartstock.finance.ProfitCalculator.ProductProfit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Data shapes for the dashboard.
 *
 * Every figure comes from the database at the moment of the request; nothing is hard-coded.
 * Sections the caller's role may not see are returned as null (see {@link DashboardResponse}).
 * Dates are the shop's local calendar dates (the store's time zone).
 */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    /** CRITICAL is more urgent than LOW. */
    public enum AlertLevel { CRITICAL, LOW }

    /**
     * A product that needs attention.
     * avgDailySales = units sold in the look-back window / number of days in it.
     * daysOfStockLeft = quantity / avgDailySales, or null when the product did not sell in the window.
     * reason is a plain-language explanation of why the product is on the list.
     */
    public record StockAlert(
            long productId,
            String name,
            String sku,
            String unit,
            BigDecimal quantity,
            BigDecimal minStockLevel,
            BigDecimal avgDailySales,
            BigDecimal daysOfStockLeft,
            int leadTimeDays,
            AlertLevel level,
            String reason) {
    }

    /**
     * Counts cover ALL products in that state; the lists hold the most urgent ones only
     * (limited by the request's "top" value).
     */
    public record StockAlertSection(
            int criticalCount,
            int lowCount,
            List<StockAlert> criticalProducts,
            List<StockAlert> lowStockProducts) {
    }

    /**
     * Today's sales. netRevenue is money for goods sold after discounts and returns, excluding
     * tax (the same definition as the profit report). taxCollected is shown separately because
     * it is not the shop's income.
     */
    public record TodaySales(
            LocalDate date,
            BigDecimal netRevenue,
            int invoiceCount,
            BigDecimal discountsGiven,
            BigDecimal taxCollected) {
    }

    /** Today's gross profit = today's net revenue - cost of goods sold (before write-offs and expenses). */
    public record TodayProfit(BigDecimal grossProfit, BigDecimal grossMarginPercent) {
    }

    /** Best-selling product by units sold (net of returns) in the look-back window. */
    public record TopSeller(
            long productId,
            String name,
            String sku,
            BigDecimal unitsSold,
            BigDecimal revenue) {
    }

    /**
     * The whole dashboard.
     *
     * Who sees what:
     *   OWNER    everything.
     *   MANAGER  everything except the financial sections (inventoryValue, todayProfit,
     *            highestProfit, lossMaking), which are null.
     *   CASHIER  totalProducts and stockAlerts only; the other sections are null.
     *
     * windowFrom..asOfDate is the look-back period used for best-selling, highest-profit,
     * loss-making and for the average daily sales behind the stock alerts.
     * inventoryValue is stock on hand valued at what the shop paid for each batch.
     */
    public record DashboardResponse(
            LocalDate asOfDate,
            OffsetDateTime generatedAt,
            String currency,
            int windowDays,
            LocalDate windowFrom,
            long totalProducts,
            BigDecimal inventoryValue,
            TodaySales todaySales,
            TodayProfit todayProfit,
            StockAlertSection stockAlerts,
            List<TopSeller> bestSelling,
            List<ProductProfit> highestProfit,
            List<ProductProfit> lossMaking,
            String stockAlertBasis) {
    }
}
