package com.smartstock.dashboard;

import com.smartstock.dashboard.StockAlertClassifier.ProductStock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;

/**
 * SQL that only the dashboard needs. Every query filters on store_id.
 * Sales, profit and product-profit figures are NOT queried here: the dashboard service reuses
 * the finance module, so the dashboard and the profit report can never disagree.
 */
@Repository
public class DashboardRepository {

    private final JdbcClient jdbc;

    public DashboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Number of active products. */
    public long countActiveProducts(long storeId) {
        return jdbc.sql("SELECT COUNT(*) FROM products WHERE store_id = :storeId AND is_active = 1")
                .param("storeId", storeId)
                .query(Long.class)
                .single();
    }

    /**
     * Value of all stock on hand: for every batch, remaining quantity x the cost paid for that
     * batch. Uses the batch cost, not today's product price.
     */
    public BigDecimal inventoryValue(long storeId) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(remaining_quantity * unit_cost), 0)
                        FROM stock_batches
                        WHERE store_id = :storeId
                        """)
                .param("storeId", storeId)
                .query(BigDecimal.class)
                .single()
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * One row per active product with what the alert rules need: stock on hand, minimum level,
     * delivery time (the product's own, otherwise its supplier's) and units sold on confirmed
     * invoices in the look-back window (UTC range, end exclusive).
     */
    public List<ProductStock> stockSnapshot(long storeId, LocalDateTime fromUtc, LocalDateTime toUtcExclusive) {
        return jdbc.sql("""
                        SELECT p.id, p.name, p.sku, p.unit, p.min_stock_level,
                               COALESCE(sb.qty, 0) AS quantity,
                               COALESCE(p.lead_time_days, s.default_lead_time_days) AS lead_time_days,
                               COALESCE(sold.units, 0) AS sold_units
                        FROM products p
                        LEFT JOIN suppliers s ON s.id = p.supplier_id AND s.store_id = p.store_id
                        LEFT JOIN (
                            SELECT product_id, SUM(remaining_quantity) AS qty
                            FROM stock_batches
                            WHERE store_id = :storeId
                            GROUP BY product_id
                        ) sb ON sb.product_id = p.id
                        LEFT JOIN (
                            SELECT sii.product_id, SUM(sii.quantity) AS units
                            FROM sales_invoice_items sii
                            JOIN sales_invoices si
                              ON si.id = sii.sales_invoice_id AND si.store_id = sii.store_id
                            WHERE sii.store_id = :storeId
                              AND si.status = 'CONFIRMED'
                              AND si.invoice_date >= :from AND si.invoice_date < :to
                            GROUP BY sii.product_id
                        ) sold ON sold.product_id = p.id
                        WHERE p.store_id = :storeId AND p.is_active = 1
                        ORDER BY p.id
                        """)
                .param("storeId", storeId)
                .param("from", fromUtc)
                .param("to", toUtcExclusive)
                .query((rs, n) -> {
                    int lead = rs.getInt("lead_time_days");
                    Integer leadTime = rs.wasNull() ? null : lead;
                    return new ProductStock(
                            rs.getLong("id"),
                            rs.getString("name"),
                            rs.getString("sku"),
                            rs.getString("unit"),
                            rs.getBigDecimal("quantity"),
                            rs.getBigDecimal("min_stock_level"),
                            leadTime,
                            rs.getBigDecimal("sold_units"));
                })
                .list();
    }
}
