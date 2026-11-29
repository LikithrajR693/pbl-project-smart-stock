package com.smartstock.dashboard;

import com.smartstock.auth.StoreAccessService.Access;
import com.smartstock.dashboard.DashboardDtos.DashboardResponse;
import com.smartstock.dashboard.DashboardDtos.StockAlert;
import com.smartstock.dashboard.DashboardDtos.StockAlertSection;
import com.smartstock.dashboard.DashboardDtos.TodayProfit;
import com.smartstock.dashboard.DashboardDtos.TodaySales;
import com.smartstock.dashboard.DashboardDtos.TopSeller;
import com.smartstock.dashboard.StockAlertClassifier.Result;
import com.smartstock.finance.FinanceRepository;
import com.smartstock.finance.FinanceRepository.StoreInfo;
import com.smartstock.finance.ProfitCalculator;
import com.smartstock.finance.ProfitCalculator.ProductProfit;
import com.smartstock.finance.ProfitCalculator.Report;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

@Service
public class DashboardService {

    private static final String ALERT_BASIS =
            "Uses recorded stock, confirmed sales in the selected window, minimum stock and supplier lead time. "
                    + "These are rule-based alerts, not a demand forecast.";

    private final DashboardRepository dashboard;
    private final FinanceRepository finance;

    public DashboardService(DashboardRepository dashboard, FinanceRepository finance) {
        this.dashboard = dashboard;
        this.finance = finance;
    }

    @Transactional(readOnly = true)
    public DashboardResponse get(long storeId, int windowDays, int top, Access caller) {
        if (windowDays != 7 && windowDays != 30 && windowDays != 90) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days must be 7, 30 or 90");
        }
        if (top < 1 || top > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "top must be between 1 and 50");
        }
        StoreInfo store = finance.findStore(storeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
        ZoneId zone = zone(store);
        LocalDate today = LocalDate.now(zone);
        LocalDate windowFrom = today.minusDays(windowDays - 1L);
        LocalDateTime windowStartUtc = windowFrom.atStartOfDay(zone)
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime todayStartUtc = today.atStartOfDay(zone)
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime tomorrowStartUtc = today.plusDays(1).atStartOfDay(zone)
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();

        Result classified = StockAlertClassifier.classify(
                dashboard.stockSnapshot(storeId, windowStartUtc, tomorrowStartUtc), windowDays);
        List<StockAlert> critical = classified.critical().stream().limit(top).toList();
        List<StockAlert> low = classified.low().stream().limit(top).toList();
        StockAlertSection alerts = new StockAlertSection(
                classified.critical().size(), classified.low().size(), critical, low);

        long totalProducts = dashboard.countActiveProducts(storeId);
        if (!caller.canManage()) {
            return new DashboardResponse(
                    today, OffsetDateTime.now(ZoneOffset.UTC), store.currency(), windowDays, windowFrom,
                    totalProducts, null, null, null, alerts, null, null, null, ALERT_BASIS);
        }

        List<ProfitCalculator.SalesLine> windowSales =
                finance.salesByProduct(storeId, windowStartUtc, tomorrowStartUtc);
        List<ProfitCalculator.ReturnLine> windowReturns =
                finance.returnsByProduct(storeId, windowStartUtc, tomorrowStartUtc);
        Report windowReport = ProfitCalculator.calculate(
                windowSales,
                windowReturns,
                finance.writeOffsByProduct(storeId, windowStartUtc, tomorrowStartUtc),
                null);
        List<ProductProfit> productProfits = windowReport.products();
        List<TopSeller> bestSelling = productProfits.stream()
                .filter(row -> row.unitsSold().signum() > 0)
                .sorted(Comparator.comparing(ProductProfit::unitsSold).reversed()
                        .thenComparing(ProductProfit::productName, String.CASE_INSENSITIVE_ORDER))
                .limit(top)
                .map(row -> new TopSeller(
                        row.productId(), row.productName(), row.sku(), row.unitsSold(), row.revenue()))
                .toList();

        List<ProfitCalculator.SalesLine> todaySales =
                finance.salesByProduct(storeId, todayStartUtc, tomorrowStartUtc);
        List<ProfitCalculator.ReturnLine> todayReturns =
                finance.returnsByProduct(storeId, todayStartUtc, tomorrowStartUtc);
        Report todayReport = ProfitCalculator.calculate(
                todaySales,
                todayReturns,
                finance.writeOffsByProduct(storeId, todayStartUtc, tomorrowStartUtc),
                null);
        var memo = finance.salesMemo(storeId, todayStartUtc, tomorrowStartUtc);
        BigDecimal revenue = todayReport.summary().netRevenue();
        BigDecimal grossProfit = todayReport.summary().grossProfit();
        BigDecimal margin = revenue.signum() > 0
                ? grossProfit.multiply(BigDecimal.valueOf(100))
                        .divide(revenue, 2, RoundingMode.HALF_UP)
                : null;

        boolean owner = caller.isOwner();
        List<ProductProfit> highest = owner
                ? productProfits.stream().filter(row -> row.profitAfterWriteOffs().signum() > 0)
                        .limit(top).toList()
                : null;
        List<ProductProfit> losses = owner
                ? productProfits.stream().filter(row -> row.profitAfterWriteOffs().signum() < 0)
                        .sorted(Comparator.comparing(ProductProfit::profitAfterWriteOffs))
                        .limit(top).toList()
                : null;
        return new DashboardResponse(
                today,
                OffsetDateTime.now(ZoneOffset.UTC),
                store.currency(),
                windowDays,
                windowFrom,
                totalProducts,
                owner ? dashboard.inventoryValue(storeId) : null,
                new TodaySales(today, revenue, memo.invoiceCount(),
                        memo.discountsGiven(), memo.taxCollected()),
                owner ? new TodayProfit(grossProfit, margin) : null,
                alerts,
                bestSelling,
                highest,
                losses,
                ALERT_BASIS);
    }

    private static ZoneId zone(StoreInfo store) {
        try {
            return ZoneId.of(store.timezone());
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Store has an invalid time zone configuration");
        }
    }
}
