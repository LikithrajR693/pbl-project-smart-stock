package com.smartstock.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Profit and loss arithmetic, with no framework dependencies so it can be tested on its own.
 * The database queries (in a later file) supply the raw totals; this class combines them.
 *
 * Definitions
 *   gross sales      Money for goods sold, AFTER discounts and EXCLUDING tax.
 *   sales returns    The part of gross sales given back for returned goods (ex-tax).
 *   net revenue      gross sales - sales returns.            (revenue is NOT profit)
 *   cost of goods    What the shop paid for the goods it sold, taken from the cost saved on each
 *   sold (COGS)      invoice line at the time of sale (so later price changes never alter it).
 *                    The cost of returned goods is taken back only if they went back on the shelf.
 *   gross profit     net revenue - COGS.
 *   stock write-offs Cost of damaged and expired stock. A real loss, but not a sale.
 *   operating        Rent, salaries, electricity ... (recorded separately by the owner).
 *   expenses
 *   net profit       gross profit - stock write-offs - operating expenses.
 *
 * Every figure is calculated per product first; the summary is the sum of the product rows,
 * so the two always agree to the cent. All money has exactly 2 decimals (HALF_UP).
 */
public final class ProfitCalculator {

    private ProfitCalculator() {
    }

    public enum ProductResult { PROFIT, LOSS, BREAK_EVEN }

    /** Goods sold in the period (confirmed invoices), totals for one product. */
    public record SalesLine(long productId, String productName, String sku,
                            BigDecimal quantity, BigDecimal revenue, BigDecimal cogs) {
    }

    /**
     * Goods returned in the period, totals for one product. revenue is the ex-tax value of the
     * returned goods; restockedCogs is the original cost of the returned goods that went back
     * into stock (0 for goods that were thrown away).
     */
    public record ReturnLine(long productId, String productName, String sku,
                             BigDecimal quantity, BigDecimal revenue, BigDecimal restockedCogs) {
    }

    /** Cost of damaged / expired stock written off in the period, for one product. */
    public record WriteOffLine(long productId, String productName, String sku, BigDecimal cost) {
    }

    /**
     * One product's result. unitsSold, revenue and costOfGoodsSold are net of returns.
     * grossMarginPercent is null when there is no positive revenue to divide by.
     * result is judged on profitAfterWriteOffs: is this product making or losing money?
     */
    public record ProductProfit(
            long productId,
            String productName,
            String sku,
            BigDecimal unitsSold,
            BigDecimal revenue,
            BigDecimal costOfGoodsSold,
            BigDecimal grossProfit,
            BigDecimal grossMarginPercent,
            BigDecimal writeOffCost,
            BigDecimal profitAfterWriteOffs,
            ProductResult result) {
    }

    /** Whole-shop result for the period. Margins are percentages of net revenue (null if revenue <= 0). */
    public record Summary(
            BigDecimal grossSales,
            BigDecimal salesReturns,
            BigDecimal netRevenue,
            BigDecimal costOfGoodsSold,
            BigDecimal grossProfit,
            BigDecimal grossMarginPercent,
            BigDecimal stockWriteOffs,
            BigDecimal operatingExpenses,
            BigDecimal netProfit,
            BigDecimal netMarginPercent) {
    }

    /** Products are sorted from most profitable to biggest loss. */
    public record Report(Summary summary, List<ProductProfit> products) {
    }

    /** Running totals for one product while the inputs are merged. */
    private static final class Acc {
        String name;
        String sku;
        BigDecimal soldQty = BigDecimal.ZERO;
        BigDecimal soldRevenue = BigDecimal.ZERO;
        BigDecimal soldCogs = BigDecimal.ZERO;
        BigDecimal returnedQty = BigDecimal.ZERO;
        BigDecimal returnedRevenue = BigDecimal.ZERO;
        BigDecimal restockedCogs = BigDecimal.ZERO;
        BigDecimal writeOff = BigDecimal.ZERO;
    }

    /**
     * @param operatingExpenses total of the active (not voided) operating expenses for the
     *                          period, or null for none
     */
    public static Report calculate(List<SalesLine> sales,
                                   List<ReturnLine> returns,
                                   List<WriteOffLine> writeOffs,
                                   BigDecimal operatingExpenses) {
        Map<Long, Acc> byProduct = new LinkedHashMap<>();

        for (SalesLine s : sales) {
            Acc a = acc(byProduct, s.productId(), s.productName(), s.sku());
            a.soldQty = a.soldQty.add(s.quantity());
            a.soldRevenue = a.soldRevenue.add(s.revenue());
            a.soldCogs = a.soldCogs.add(s.cogs());
        }
        for (ReturnLine r : returns) {
            Acc a = acc(byProduct, r.productId(), r.productName(), r.sku());
            a.returnedQty = a.returnedQty.add(r.quantity());
            a.returnedRevenue = a.returnedRevenue.add(r.revenue());
            a.restockedCogs = a.restockedCogs.add(r.restockedCogs());
        }
        for (WriteOffLine w : writeOffs) {
            Acc a = acc(byProduct, w.productId(), w.productName(), w.sku());
            a.writeOff = a.writeOff.add(w.cost());
        }

        List<ProductProfit> products = new ArrayList<>();
        BigDecimal grossSales = BigDecimal.ZERO;
        BigDecimal salesReturns = BigDecimal.ZERO;
        BigDecimal cogsTotal = BigDecimal.ZERO;
        BigDecimal writeOffTotal = BigDecimal.ZERO;

        for (Map.Entry<Long, Acc> e : byProduct.entrySet()) {
            Acc a = e.getValue();
            BigDecimal sold = money(a.soldRevenue);
            BigDecimal returned = money(a.returnedRevenue);
            BigDecimal revenue = sold.subtract(returned);
            BigDecimal cogs = money(a.soldCogs).subtract(money(a.restockedCogs));
            BigDecimal grossProfit = revenue.subtract(cogs);
            BigDecimal writeOff = money(a.writeOff);
            BigDecimal after = grossProfit.subtract(writeOff);

            products.add(new ProductProfit(
                    e.getKey(), a.name, a.sku,
                    a.soldQty.subtract(a.returnedQty),
                    revenue, cogs, grossProfit, percent(grossProfit, revenue),
                    writeOff, after, resultOf(after)));

            grossSales = grossSales.add(sold);
            salesReturns = salesReturns.add(returned);
            cogsTotal = cogsTotal.add(cogs);
            writeOffTotal = writeOffTotal.add(writeOff);
        }

        products.sort(Comparator.comparing(ProductProfit::profitAfterWriteOffs).reversed()
                .thenComparing(ProductProfit::productName, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(ProductProfit::productId));

        BigDecimal netRevenue = grossSales.subtract(salesReturns);
        BigDecimal grossProfit = netRevenue.subtract(cogsTotal);
        BigDecimal expenses = money(operatingExpenses);
        BigDecimal netProfit = grossProfit.subtract(writeOffTotal).subtract(expenses);

        Summary summary = new Summary(
                grossSales, salesReturns, netRevenue, cogsTotal,
                grossProfit, percent(grossProfit, netRevenue),
                writeOffTotal, expenses,
                netProfit, percent(netProfit, netRevenue));
        return new Report(summary, List.copyOf(products));
    }

    private static Acc acc(Map<Long, Acc> map, long productId, String name, String sku) {
        Acc a = map.computeIfAbsent(productId, id -> new Acc());
        if (a.name == null) {
            a.name = name;
            a.sku = sku;
        }
        return a;
    }

    private static ProductResult resultOf(BigDecimal profit) {
        int sign = profit.signum();
        return sign > 0 ? ProductResult.PROFIT : sign < 0 ? ProductResult.LOSS : ProductResult.BREAK_EVEN;
    }

    /** part / whole as a percentage with 2 decimals, or null when whole is not positive. */
    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        if (whole.signum() <= 0) {
            return null;
        }
        return part.multiply(BigDecimal.valueOf(100)).divide(whole, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }
}
