package com.smartstock.purchasing;

import com.smartstock.dashboard.DashboardRepository;
import com.smartstock.dashboard.StockAlertClassifier.ProductStock;
import com.smartstock.purchasing.ProcurementDtos.Point;
import com.smartstock.purchasing.ProcurementDtos.Recommendation;
import com.smartstock.purchasing.ProcurementDtos.RecommendationDetail;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Store-scoped reorder guidance from recorded sales and current stock.
 * It deliberately does not claim to be an ML demand forecast or a market-price feed.
 */
@Service
public class ProcurementService {

    private static final int HISTORY_DAYS = 30;
    private static final int FORECAST_DAYS = 30;
    private static final int TARGET_BUFFER_DAYS = 14;
    private static final String METHOD =
            "Rule-based baseline: trailing 30-calendar-day confirmed sales rate; not a machine-learning forecast.";
    private final DashboardRepository dashboard;
    private final JdbcClient jdbc;

    public ProcurementService(DashboardRepository dashboard, JdbcClient jdbc) {
        this.dashboard = dashboard;
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<Recommendation> recommendations(long storeId) {
        return data(storeId).stream()
                .filter(row -> row.recommendation().recommendedQuantity() != null
                        && row.recommendation().recommendedQuantity().signum() > 0)
                .map(RecommendationData::recommendation)
                .sorted(Comparator.comparingInt((Recommendation row) -> priorityOrder(row.priority()))
                        .thenComparing(Recommendation::stockoutDays,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Recommendation::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    @Transactional(readOnly = true)
    public RecommendationDetail detail(long storeId, long productId) {
        RecommendationData data = data(storeId).stream()
                .filter(row -> row.stock().productId() == productId)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        Recommendation recommendation = data.recommendation();
        BigDecimal dailyRate = data.dailyRate();
        List<Point> forecast = dailyRate == null ? List.of() : forecast(data.today(), dailyRate);
        return new RecommendationDetail(
                recommendation.productId(), recommendation.name(), recommendation.unit(),
                recommendation.currentStock(), recommendation.forecastUnits(), recommendation.horizonDays(),
                recommendation.stockoutDays(), recommendation.stockoutDate(), null, recommendation.priceUnit(),
                null, null, null, recommendation.priority(), recommendation.recommendedQuantity(),
                recommendation.recommendedPurchaseDate(), null, recommendation.explanation(),
                data.salesHistory(), forecast, List.of(), List.of());
    }

    private List<RecommendationData> data(long storeId) {
        StoreClock store = store(storeId);
        LocalDate today = LocalDate.now(store.zone());
        LocalDate from = today.minusDays(HISTORY_DAYS - 1L);
        LocalDateTime fromUtc = from.atStartOfDay(store.zone())
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime toUtc = today.plusDays(1).atStartOfDay(store.zone())
                .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        List<ProductStock> products = dashboard.stockSnapshot(storeId, fromUtc, toUtc);
        Map<Long, Map<LocalDate, BigDecimal>> sales = salesByLocalDate(storeId, fromUtc, toUtc, store.zone());
        List<RecommendationData> result = new ArrayList<>();
        for (ProductStock product : products) {
            Map<LocalDate, BigDecimal> productSales = sales.getOrDefault(product.productId(), Map.of());
            List<Point> history = new ArrayList<>();
            BigDecimal total = BigDecimal.ZERO;
            int sellingDays = 0;
            for (int i = 0; i < HISTORY_DAYS; i++) {
                LocalDate date = from.plusDays(i);
                BigDecimal quantity = productSales.getOrDefault(date, BigDecimal.ZERO);
                history.add(new Point(date, quantity, null, null));
                total = total.add(quantity);
                if (quantity.signum() > 0) sellingDays++;
            }
            boolean enoughSales = sellingDays >= 7;
            BigDecimal dailyRate = enoughSales
                    ? total.max(BigDecimal.ZERO).divide(BigDecimal.valueOf(HISTORY_DAYS), 6, RoundingMode.HALF_UP)
                    : null;
            result.add(new RecommendationData(product, today, history, dailyRate,
                    makeRecommendation(product, today, total, dailyRate)));
        }
        return result;
    }

    private Map<Long, Map<LocalDate, BigDecimal>> salesByLocalDate(
            long storeId, LocalDateTime fromUtc, LocalDateTime toUtc, ZoneId zone) {
        return jdbc.sql("""
                        SELECT events.product_id, events.event_at, SUM(events.units) AS units
                        FROM (
                            SELECT sii.product_id, si.invoice_date AS event_at, SUM(sii.quantity) AS units
                            FROM sales_invoice_items sii
                            JOIN sales_invoices si
                              ON si.id = sii.sales_invoice_id AND si.store_id = sii.store_id
                            WHERE sii.store_id = :storeId AND si.status = 'CONFIRMED'
                              AND si.invoice_date >= :from AND si.invoice_date < :to
                            GROUP BY sii.product_id, si.invoice_date
                            UNION ALL
                            SELECT sii.product_id, sr.returned_at AS event_at, -SUM(sr.quantity_returned) AS units
                            FROM sales_returns sr
                            JOIN sales_invoice_items sii
                              ON sii.id = sr.sales_invoice_item_id AND sii.store_id = sr.store_id
                            JOIN sales_invoices si
                              ON si.id = sii.sales_invoice_id AND si.store_id = sii.store_id
                            WHERE sr.store_id = :storeId AND si.status = 'CONFIRMED'
                              AND sr.returned_at >= :from AND sr.returned_at < :to
                            GROUP BY sii.product_id, sr.returned_at
                        ) events
                        GROUP BY events.product_id, events.event_at
                        ORDER BY events.product_id, events.event_at
                        """)
                .param("storeId", storeId).param("from", fromUtc).param("to", toUtc)
                .query((rs, n) -> new DatedSale(
                        rs.getLong("product_id"),
                        rs.getTimestamp("event_at").toLocalDateTime()
                                .atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate(),
                        rs.getBigDecimal("units")))
                .list()
                .stream()
                .collect(
                        HashMap::new,
                        (Map<Long, Map<LocalDate, BigDecimal>> map, DatedSale sale) ->
                                map.computeIfAbsent(sale.productId(), ignored -> new HashMap<>())
                                        .merge(sale.date(), sale.units(), BigDecimal::add),
                        (left, right) -> right.forEach((productId, daily) ->
                                daily.forEach((date, units) -> left
                                        .computeIfAbsent(productId, ignored -> new HashMap<>())
                                        .merge(date, units, BigDecimal::add))));
    }

    private Recommendation makeRecommendation(
            ProductStock product, LocalDate today, BigDecimal recentUnits, BigDecimal dailyRate) {
        BigDecimal stock = product.quantity().max(BigDecimal.ZERO);
        Integer leadDays = product.leadTimeDays() == null ? 1 : product.leadTimeDays();
        BigDecimal forecast = dailyRate == null ? null
                : dailyRate.multiply(BigDecimal.valueOf(FORECAST_DAYS)).setScale(3, RoundingMode.HALF_UP);
        BigDecimal stockoutDays = dailyRate == null || dailyRate.signum() == 0 ? null
                : stock.divide(dailyRate, 1, RoundingMode.HALF_UP);
        LocalDate stockoutDate = stockoutDays == null ? null
                : today.plusDays(Math.max(0, stockoutDays.setScale(0, RoundingMode.CEILING).longValue()));
        BigDecimal targetStock = product.minStockLevel() == null ? BigDecimal.ZERO : product.minStockLevel();
        if (dailyRate != null) {
            BigDecimal demandTarget = dailyRate.multiply(
                    BigDecimal.valueOf(leadDays + TARGET_BUFFER_DAYS));
            targetStock = targetStock.max(demandTarget);
        }
        BigDecimal recommended = targetStock.subtract(stock).max(BigDecimal.ZERO)
                .setScale(3, RoundingMode.CEILING);

        String priority = null;
        if (recommended.signum() > 0) {
            if (stock.signum() == 0 || (stockoutDays != null
                    && stockoutDays.compareTo(BigDecimal.valueOf(leadDays)) <= 0)) {
                priority = "CRITICAL";
            } else if (stock.compareTo(product.minStockLevel() == null
                    ? BigDecimal.ZERO : product.minStockLevel()) <= 0) {
                priority = "HIGH";
            } else if (stockoutDays != null
                    && stockoutDays.compareTo(BigDecimal.valueOf(leadDays + 7L)) <= 0) {
                priority = "MEDIUM";
            } else {
                priority = "LOW";
            }
        }

        List<String> explanation = new ArrayList<>();
        if (dailyRate == null) {
            explanation.add("Fewer than seven days with recorded sales in the last 30 days; demand estimate is withheld.");
        } else {
            explanation.add(METHOD);
            explanation.add("Estimated average demand is " + dailyRate.setScale(3, RoundingMode.HALF_UP)
                    + " units per day from " + recentUnits.stripTrailingZeros().toPlainString()
                    + " confirmed units.");
        }
        if (product.minStockLevel() != null && product.minStockLevel().signum() > 0) {
            explanation.add("The target also respects the store's minimum stock level of "
                    + product.minStockLevel().stripTrailingZeros().toPlainString() + ".");
        }
        explanation.add("No external price source is configured; market price and trend are not provided.");

        return new Recommendation(
                product.productId(), product.name(), product.unit(), stock, forecast,
                dailyRate == null ? null : FORECAST_DAYS, stockoutDays, stockoutDate,
                null, product.unit(), null, null, null, priority,
                recommended.signum() == 0 ? BigDecimal.ZERO.setScale(3) : recommended,
                recommended.signum() == 0 || stockoutDate == null ? null
                        : stockoutDate.minusDays(leadDays),
                null, List.copyOf(explanation));
    }

    private StoreClock store(long storeId) {
        return jdbc.sql("SELECT timezone FROM stores WHERE id = :storeId")
                .param("storeId", storeId)
                .query((rs, n) -> {
                    try {
                        return new StoreClock(ZoneId.of(rs.getString("timezone")));
                    } catch (DateTimeException e) {
                        throw new IllegalStateException("Store has an invalid time zone configuration", e);
                    }
                })
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
    }

    private static List<Point> forecast(LocalDate today, BigDecimal dailyRate) {
        List<Point> points = new ArrayList<>(FORECAST_DAYS);
        for (int i = 1; i <= FORECAST_DAYS; i++) {
            points.add(new Point(today.plusDays(i), dailyRate.setScale(3, RoundingMode.HALF_UP), null, null));
        }
        return List.copyOf(points);
    }

    private static int priorityOrder(String priority) {
        if (priority == null) return 4;
        return switch (priority) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            default -> 3;
        };
    }

    private record StoreClock(ZoneId zone) {
    }

    private record DatedSale(long productId, LocalDate date, BigDecimal units) {
    }

    private record RecommendationData(
            ProductStock stock, LocalDate today, List<Point> salesHistory,
            BigDecimal dailyRate, Recommendation recommendation) {
    }
}
