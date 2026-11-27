package com.smartstock.finance;

import com.smartstock.finance.FinanceDtos.ExpenseCategoryTotal;
import com.smartstock.finance.FinanceDtos.ExpenseCategory;
import com.smartstock.finance.FinanceDtos.ExpenseSearch;
import com.smartstock.finance.FinanceDtos.SalesMemo;
import com.smartstock.finance.ProfitCalculator.ReturnLine;
import com.smartstock.finance.ProfitCalculator.SalesLine;
import com.smartstock.finance.ProfitCalculator.WriteOffLine;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * All SQL for the financial reports and operating expenses. Every query filters on store_id.
 *
 * Time ranges for sales data are UTC timestamps (from inclusive, to exclusive); the service
 * converts the shop's local dates into them. Expense dates are plain local dates.
 */
@Repository
public class FinanceRepository {

    private static final String SELECT_EXPENSE = """
            SELECT e.id, e.category, e.description, e.amount, e.expense_date,
                   e.voided_at, vu.full_name AS voided_by_name, e.void_reason,
                   ru.full_name AS recorded_by_name, e.created_at
            FROM operating_expenses e
            JOIN users ru ON ru.id = e.recorded_by_user_id
            LEFT JOIN users vu ON vu.id = e.voided_by_user_id
            """;

    private final JdbcClient jdbc;

    public FinanceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ----------------------------------------------------------------- records

    public record StoreInfo(String timezone, String currency) {
    }

    public record ExpenseRow(
            long id,
            String category,
            String description,
            BigDecimal amount,
            LocalDate expenseDate,
            LocalDateTime voidedAt,
            String voidedByName,
            String voidReason,
            String recordedByName,
            LocalDateTime recordedAt) {
    }

    public record ExpenseSearchResult(List<ExpenseRow> rows, long totalItems) {
    }

    // ------------------------------------------------------------------- store

    public Optional<StoreInfo> findStore(long storeId) {
        return jdbc.sql("SELECT timezone, currency_code FROM stores WHERE id = :id")
                .param("id", storeId)
                .query((rs, n) -> new StoreInfo(rs.getString("timezone"), rs.getString("currency_code")))
                .optional();
    }

    // ----------------------------------------------------------- sales figures

    /**
     * Goods sold per product on confirmed invoices in the period.
     * revenue is the sum of line totals (after discounts, before tax);
     * cogs is the cost saved on each line when it was sold.
     */
    public List<SalesLine> salesByProduct(long storeId, LocalDateTime fromUtc, LocalDateTime toUtcExclusive) {
        return jdbc.sql("""
                        SELECT sii.product_id, p.name, p.sku,
                               SUM(sii.quantity) AS quantity,
                               SUM(sii.line_total) AS revenue,
                               SUM(sii.cost_of_goods_sold) AS cogs
                        FROM sales_invoice_items sii
                        JOIN sales_invoices si ON si.id = sii.sales_invoice_id AND si.store_id = sii.store_id
                        JOIN products p ON p.id = sii.product_id AND p.store_id = sii.store_id
                        WHERE sii.store_id = :storeId
                          AND si.status = 'CONFIRMED'
                          AND si.invoice_date >= :from AND si.invoice_date < :to
                        GROUP BY sii.product_id, p.name, p.sku
                        """)
                .param("storeId", storeId)
                .param("from", fromUtc)
                .param("to", toUtcExclusive)
                .query((rs, n) -> new SalesLine(
                        rs.getLong("product_id"), rs.getString("name"), rs.getString("sku"),
                        rs.getBigDecimal("quantity"), rs.getBigDecimal("revenue"), rs.getBigDecimal("cogs")))
                .list();
    }

    /**
     * Goods returned per product, by the date of the RETURN. The revenue given back is the
     * returned share of the original line total (ex-tax). The cost is taken back only for
     * goods that were put back on the shelf (restock = 1).
     */
    public List<ReturnLine> returnsByProduct(long storeId, LocalDateTime fromUtc, LocalDateTime toUtcExclusive) {
        return jdbc.sql("""
                        SELECT sii.product_id, p.name, p.sku,
                               SUM(sr.quantity_returned) AS quantity,
                               SUM(ROUND(sii.line_total * sr.quantity_returned / sii.quantity, 2)) AS revenue,
                               SUM(CASE WHEN sr.restock = 1
                                        THEN ROUND(sii.cost_of_goods_sold * sr.quantity_returned / sii.quantity, 2)
                                        ELSE 0 END) AS restocked_cogs
                        FROM sales_returns sr
                        JOIN sales_invoice_items sii ON sii.id = sr.sales_invoice_item_id AND sii.store_id = sr.store_id
                        JOIN sales_invoices si ON si.id = sii.sales_invoice_id AND si.store_id = sii.store_id
                        JOIN products p ON p.id = sii.product_id AND p.store_id = sii.store_id
                        WHERE sr.store_id = :storeId
                          AND si.status = 'CONFIRMED'
                          AND sr.returned_at >= :from AND sr.returned_at < :to
                        GROUP BY sii.product_id, p.name, p.sku
                        """)
                .param("storeId", storeId)
                .param("from", fromUtc)
                .param("to", toUtcExclusive)
                .query((rs, n) -> new ReturnLine(
                        rs.getLong("product_id"), rs.getString("name"), rs.getString("sku"),
                        rs.getBigDecimal("quantity"), rs.getBigDecimal("revenue"), rs.getBigDecimal("restocked_cogs")))
                .list();
    }

    /**
     * Cost of damaged and expired stock per product, at the cost of the batch it came from.
     * Stock-count adjustments are deliberately not included.
     */
    public List<WriteOffLine> writeOffsByProduct(long storeId, LocalDateTime fromUtc, LocalDateTime toUtcExclusive) {
        return jdbc.sql("""
                        SELECT m.product_id, p.name, p.sku,
                               SUM(-m.quantity_change * m.unit_cost) AS cost
                        FROM stock_movements m
                        JOIN products p ON p.id = m.product_id AND p.store_id = m.store_id
                        WHERE m.store_id = :storeId
                          AND m.movement_type IN ('DAMAGE', 'EXPIRED')
                          AND m.created_at >= :from AND m.created_at < :to
                        GROUP BY m.product_id, p.name, p.sku
                        """)
                .param("storeId", storeId)
                .param("from", fromUtc)
                .param("to", toUtcExclusive)
                .query((rs, n) -> new WriteOffLine(
                        rs.getLong("product_id"), rs.getString("name"), rs.getString("sku"),
                        rs.getBigDecimal("cost")))
                .list();
    }

    /** Invoice count, discounts and tax of the period: information only, not part of profit. */
    public SalesMemo salesMemo(long storeId, LocalDateTime fromUtc, LocalDateTime toUtcExclusive) {
        return jdbc.sql("""
                        SELECT COUNT(*) AS invoice_count,
                               COALESCE(SUM(discount_amount), 0) AS discounts,
                               COALESCE(SUM(tax_amount), 0) AS tax
                        FROM sales_invoices
                        WHERE store_id = :storeId AND status = 'CONFIRMED'
                          AND invoice_date >= :from AND invoice_date < :to
                        """)
                .param("storeId", storeId)
                .param("from", fromUtc)
                .param("to", toUtcExclusive)
                .query((rs, n) -> new SalesMemo(
                        rs.getInt("invoice_count"), rs.getBigDecimal("discounts"), rs.getBigDecimal("tax")))
                .single();
    }

    // ---------------------------------------------------------------- expenses

    /** Active (not voided) expenses per category between two local dates, both inclusive. */
    public List<ExpenseCategoryTotal> expenseTotalsByCategory(long storeId, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        SELECT category, SUM(amount) AS total
                        FROM operating_expenses
                        WHERE store_id = :storeId AND voided_at IS NULL
                          AND expense_date >= :from AND expense_date <= :to
                        GROUP BY category
                        ORDER BY category
                        """)
                .param("storeId", storeId)
                .param("from", from)
                .param("to", to)
                .query((rs, n) -> new ExpenseCategoryTotal(
                        ExpenseCategory.valueOf(rs.getString("category")), rs.getBigDecimal("total")))
                .list();
    }

    public long insertExpense(long storeId, String category, String description, BigDecimal amount,
                              LocalDate expenseDate, long userId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO operating_expenses
                            (store_id, category, description, amount, expense_date, recorded_by_user_id)
                        VALUES
                            (:storeId, :category, :description, :amount, :expenseDate, :userId)
                        """)
                .param("storeId", storeId)
                .param("category", category)
                .param("description", description)
                .param("amount", amount)
                .param("expenseDate", expenseDate)
                .param("userId", userId)
                .update(keys);
        return keys.getKey().longValue();
    }

    public Optional<ExpenseRow> findExpense(long storeId, long expenseId) {
        return jdbc.sql(SELECT_EXPENSE + " WHERE e.id = :id AND e.store_id = :storeId")
                .param("id", expenseId)
                .param("storeId", storeId)
                .query((rs, n) -> mapExpense(rs))
                .optional();
    }

    /**
     * Voids an active expense. Returns 0 if it does not exist in this store or was already
     * voided, so a repeated request cannot overwrite the first reason.
     */
    public int voidExpense(long storeId, long expenseId, long userId, String reason) {
        return jdbc.sql("""
                        UPDATE operating_expenses
                        SET voided_at = UTC_TIMESTAMP(), voided_by_user_id = :userId, void_reason = :reason
                        WHERE id = :id AND store_id = :storeId AND voided_at IS NULL
                        """)
                .param("userId", userId)
                .param("reason", reason)
                .param("id", expenseId)
                .param("storeId", storeId)
                .update();
    }

    public ExpenseSearchResult searchExpenses(long storeId, ExpenseSearch s) {
        StringBuilder where = new StringBuilder(" WHERE e.store_id = :storeId");
        Map<String, Object> params = new HashMap<>();
        params.put("storeId", storeId);

        if (!s.includeVoided()) {
            where.append(" AND e.voided_at IS NULL");
        }
        if (s.from() != null) {
            where.append(" AND e.expense_date >= :from");
            params.put("from", s.from());
        }
        if (s.to() != null) {
            where.append(" AND e.expense_date <= :to");
            params.put("to", s.to());
        }
        if (s.category() != null) {
            where.append(" AND e.category = :category");
            params.put("category", s.category().name());
        }

        long total = jdbc.sql("SELECT COUNT(*) FROM operating_expenses e" + where)
                .params(params)
                .query(Long.class)
                .single();

        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", s.size());
        pageParams.put("offset", (long) s.page() * s.size());

        List<ExpenseRow> rows = jdbc.sql(SELECT_EXPENSE + where
                        + " ORDER BY e.expense_date DESC, e.id DESC LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query((rs, n) -> mapExpense(rs))
                .list();
        return new ExpenseSearchResult(rows, total);
    }

    // ----------------------------------------------------------------- helpers

    private static ExpenseRow mapExpense(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ExpenseRow(
                rs.getLong("id"),
                rs.getString("category"),
                rs.getString("description"),
                rs.getBigDecimal("amount"),
                rs.getObject("expense_date", LocalDate.class),
                rs.getObject("voided_at", LocalDateTime.class),
                rs.getString("voided_by_name"),
                rs.getString("void_reason"),
                rs.getString("recorded_by_name"),
                rs.getObject("created_at", LocalDateTime.class));
    }
}
