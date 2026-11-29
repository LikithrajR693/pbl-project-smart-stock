package com.smartstock.inventory;

import com.smartstock.inventory.InventoryDtos.MovementSearch;
import com.smartstock.inventory.InventoryDtos.StockSearch;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * All SQL for stock batches and stock movements.
 * Every query filters on store_id.
 *
 * Concurrency rule: any operation that changes the stock of a product must first call
 * lockProduct(...) inside its transaction. The row lock makes changes to the same product
 * run one at a time, so two requests can never both spend the same stock.
 * (The billing module must follow the same rule.)
 */
@Repository
public class InventoryRepository {

    /** Order in which batches are used up: earliest expiry first, then oldest first. */
    private static final String BATCH_ORDER = "(expiry_date IS NULL), expiry_date, received_at, id";

    private static final Map<String, String> STOCK_SORT_COLUMNS = Map.of(
            "name", "p.name",
            "sku", "p.sku",
            "quantity", "COALESCE(sb.qty, 0)");

    private static final String STOCK_SELECT = """
            SELECT p.id, p.name, p.sku, p.unit, p.category_id, c.name AS category_name,
                   p.min_stock_level, p.is_active,
                   COALESCE(sb.qty, 0) AS quantity,
                   COALESCE(sb.val, 0) AS stock_value
            """;

    private static final String STOCK_FROM = """
            FROM products p
            LEFT JOIN product_categories c ON c.id = p.category_id AND c.store_id = p.store_id
            LEFT JOIN (
                SELECT product_id,
                       SUM(remaining_quantity) AS qty,
                       SUM(remaining_quantity * unit_cost) AS val
                FROM stock_batches
                WHERE store_id = :storeId
                GROUP BY product_id
            ) sb ON sb.product_id = p.id
            """;

    private static final String MOVEMENT_SELECT = """
            SELECT m.id, m.product_id, p.name AS product_name, p.sku, m.batch_id,
                   m.movement_type, m.quantity_change, m.unit_cost, m.reason,
                   m.created_by_user_id, u.full_name AS created_by_name, m.created_at
            FROM stock_movements m
            JOIN products p ON p.id = m.product_id AND p.store_id = m.store_id
            LEFT JOIN users u ON u.id = m.created_by_user_id
            """;

    private final JdbcClient jdbc;

    public InventoryRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ----------------------------------------------------------------- records

    /** The locked product row. */
    public record ProductLock(long id, String name, String sku, BigDecimal purchasePrice, boolean active) {
    }

    /** A batch with stock still on the shelf (or a single batch looked up by id). */
    public record BatchStock(long id, BigDecimal remaining, BigDecimal unitCost) {
    }

    public record BatchRow(
            long id,
            String source,
            String batchCode,
            BigDecimal unitCost,
            BigDecimal initialQuantity,
            BigDecimal remainingQuantity,
            LocalDateTime receivedAt,
            LocalDate manufacturedDate,
            LocalDate expiryDate) {
    }

    public record StockRow(
            long productId,
            String name,
            String sku,
            String unit,
            Long categoryId,
            String categoryName,
            BigDecimal minStockLevel,
            boolean active,
            BigDecimal quantity,
            BigDecimal stockValue) {
    }

    public record StockSearchResult(List<StockRow> rows, long totalItems) {
    }

    public record MovementRow(
            long id,
            long productId,
            String productName,
            String sku,
            long batchId,
            String movementType,
            BigDecimal quantityChange,
            BigDecimal unitCost,
            String reason,
            Long createdByUserId,
            String createdByName,
            LocalDateTime createdAt) {
    }

    public record MovementSearchResult(List<MovementRow> rows, long totalItems) {
    }

    public static boolean isStockSortable(String field) {
        return STOCK_SORT_COLUMNS.containsKey(field);
    }

    // ---------------------------------------------------------- locking / checks

    /**
     * Locks the product row until the transaction ends and returns it.
     * Empty if the product does not exist in this store.
     */
    public Optional<ProductLock> lockProduct(long storeId, long productId) {
        return jdbc.sql("""
                        SELECT id, name, sku, purchase_price, is_active
                        FROM products
                        WHERE id = :id AND store_id = :storeId
                        FOR UPDATE
                        """)
                .param("id", productId)
                .param("storeId", storeId)
                .query((rs, n) -> new ProductLock(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("sku"),
                        rs.getBigDecimal("purchase_price"),
                        rs.getBoolean("is_active")))
                .optional();
    }

    /** True if the product already has any movement that is not opening stock. */
    public boolean hasNonOpeningMovements(long storeId, long productId) {
        Long count = jdbc.sql("""
                        SELECT COUNT(*) FROM stock_movements
                        WHERE store_id = :storeId AND product_id = :productId
                          AND movement_type <> 'OPENING_STOCK'
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .query(Long.class)
                .single();
        return count > 0;
    }

    public BigDecimal currentQuantity(long storeId, long productId) {
        return jdbc.sql("""
                        SELECT COALESCE(SUM(remaining_quantity), 0) FROM stock_batches
                        WHERE store_id = :storeId AND product_id = :productId
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .query(BigDecimal.class)
                .single();
    }

    // ------------------------------------------------------------------ writes

    /** source is OPENING or ADJUSTMENT (PURCHASE batches are created by goods receipts). */
    public long insertBatch(long storeId, long productId, String source, String batchCode,
                            BigDecimal unitCost, BigDecimal quantity,
                            LocalDate manufacturedDate, LocalDate expiryDate) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO stock_batches
                            (store_id, product_id, source, batch_code, unit_cost,
                             initial_quantity, remaining_quantity, received_at,
                             manufactured_date, expiry_date)
                        VALUES
                            (:storeId, :productId, :source, :batchCode, :unitCost,
                             :quantity, :quantity, UTC_TIMESTAMP(),
                             :manufacturedDate, :expiryDate)
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .param("source", source)
                .param("batchCode", batchCode)
                .param("unitCost", unitCost)
                .param("quantity", quantity)
                .param("manufacturedDate", manufacturedDate)
                .param("expiryDate", expiryDate)
                .update(keys);
        return keys.getKey().longValue();
    }

    /**
     * Takes quantity out of one batch. The WHERE clause refuses to go below zero;
     * the return value is 0 in that case and the caller must treat it as a failure.
     */
    public int reduceBatch(long storeId, long batchId, BigDecimal quantity) {
        return jdbc.sql("""
                        UPDATE stock_batches
                        SET remaining_quantity = remaining_quantity - :quantity
                        WHERE id = :batchId AND store_id = :storeId
                          AND remaining_quantity >= :quantity
                        """)
                .param("quantity", quantity)
                .param("batchId", batchId)
                .param("storeId", storeId)
                .update();
    }

    /** Appends one row to the stock ledger. quantityChange is signed (+ in, - out). */
    public long insertMovement(long storeId, long productId, long batchId, String movementType,
                               BigDecimal quantityChange, BigDecimal unitCost,
                               String reason, long userId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO stock_movements
                            (store_id, product_id, batch_id, movement_type, quantity_change,
                             unit_cost, reason, created_by_user_id)
                        VALUES
                            (:storeId, :productId, :batchId, :movementType, :quantityChange,
                             :unitCost, :reason, :userId)
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .param("batchId", batchId)
                .param("movementType", movementType)
                .param("quantityChange", quantityChange)
                .param("unitCost", unitCost)
                .param("reason", reason)
                .param("userId", userId)
                .update(keys);
        return keys.getKey().longValue();
    }

    // ------------------------------------------------------------------- reads

    /** Batches that still hold stock, in the order they should be used up. */
    public List<BatchStock> consumableBatches(long storeId, long productId) {
        return jdbc.sql("""
                        SELECT id, remaining_quantity, unit_cost FROM stock_batches
                        WHERE store_id = :storeId AND product_id = :productId
                          AND remaining_quantity > 0
                        ORDER BY\s""" + BATCH_ORDER)
                .param("storeId", storeId)
                .param("productId", productId)
                .query((rs, n) -> new BatchStock(
                        rs.getLong("id"),
                        rs.getBigDecimal("remaining_quantity"),
                        rs.getBigDecimal("unit_cost")))
                .list();
    }

    /** One specific batch of this product in this store (even if it is empty). */
    public Optional<BatchStock> findBatch(long storeId, long productId, long batchId) {
        return jdbc.sql("""
                        SELECT id, remaining_quantity, unit_cost FROM stock_batches
                        WHERE id = :batchId AND store_id = :storeId AND product_id = :productId
                        """)
                .param("batchId", batchId)
                .param("storeId", storeId)
                .param("productId", productId)
                .query((rs, n) -> new BatchStock(
                        rs.getLong("id"),
                        rs.getBigDecimal("remaining_quantity"),
                        rs.getBigDecimal("unit_cost")))
                .optional();
    }

    public List<BatchRow> listBatches(long storeId, long productId) {
        return jdbc.sql("""
                        SELECT id, source, batch_code, unit_cost, initial_quantity,
                               remaining_quantity, received_at, manufactured_date, expiry_date
                        FROM stock_batches
                        WHERE store_id = :storeId AND product_id = :productId
                          AND remaining_quantity > 0
                        ORDER BY\s""" + BATCH_ORDER)
                .param("storeId", storeId)
                .param("productId", productId)
                .query((rs, n) -> new BatchRow(
                        rs.getLong("id"),
                        rs.getString("source"),
                        rs.getString("batch_code"),
                        rs.getBigDecimal("unit_cost"),
                        rs.getBigDecimal("initial_quantity"),
                        rs.getBigDecimal("remaining_quantity"),
                        rs.getObject("received_at", LocalDateTime.class),
                        rs.getObject("manufactured_date", LocalDate.class),
                        rs.getObject("expiry_date", LocalDate.class)))
                .list();
    }

    public Optional<StockRow> findStock(long storeId, long productId) {
        return jdbc.sql(STOCK_SELECT + STOCK_FROM + " WHERE p.store_id = :storeId AND p.id = :productId")
                .param("storeId", storeId)
                .param("productId", productId)
                .query(InventoryRepository::mapStock)
                .optional();
    }

    public StockSearchResult searchStock(long storeId, StockSearch s) {
        StringBuilder where = new StringBuilder(" WHERE p.store_id = :storeId");
        Map<String, Object> params = new HashMap<>();
        params.put("storeId", storeId);

        if (!s.includeInactive()) {
            where.append(" AND p.is_active = 1");
        }
        if (s.q() != null && !s.q().isBlank()) {
            where.append(" AND (p.name LIKE :q ESCAPE '!' OR p.sku LIKE :q ESCAPE '!')");
            params.put("q", "%" + escapeLike(s.q().trim()) + "%");
        }
        if (s.categoryId() != null) {
            where.append(" AND p.category_id = :categoryId");
            params.put("categoryId", s.categoryId());
        }
        if (s.lowOnly()) {
            where.append(" AND COALESCE(sb.qty, 0) <= p.min_stock_level");
        }

        long total = jdbc.sql("SELECT COUNT(*) " + STOCK_FROM + where)
                .params(params)
                .query(Long.class)
                .single();

        // The sort expression comes from a fixed whitelist, never straight from the request.
        String column = STOCK_SORT_COLUMNS.getOrDefault(s.sort(), "p.name");
        String direction = s.ascending() ? "ASC" : "DESC";

        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", s.size());
        pageParams.put("offset", (long) s.page() * s.size());

        List<StockRow> rows = jdbc.sql(STOCK_SELECT + STOCK_FROM + where
                        + " ORDER BY " + column + " " + direction + ", p.id ASC"
                        + " LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query(InventoryRepository::mapStock)
                .list();

        return new StockSearchResult(rows, total);
    }

    public List<MovementRow> findMovementsByIds(long storeId, List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(MOVEMENT_SELECT + " WHERE m.store_id = :storeId AND m.id IN (:ids) ORDER BY m.id")
                .param("storeId", storeId)
                .param("ids", ids)
                .query(InventoryRepository::mapMovement)
                .list();
    }

    public MovementSearchResult searchMovements(long storeId, MovementSearch s) {
        StringBuilder where = new StringBuilder(" WHERE m.store_id = :storeId");
        Map<String, Object> params = new HashMap<>();
        params.put("storeId", storeId);

        if (s.productId() != null) {
            where.append(" AND m.product_id = :productId");
            params.put("productId", s.productId());
        }
        if (s.type() != null) {
            where.append(" AND m.movement_type = :type");
            params.put("type", s.type().name());
        }
        if (s.from() != null) {
            where.append(" AND m.created_at >= :from");
            params.put("from", s.from().atStartOfDay());
        }
        if (s.to() != null) {
            where.append(" AND m.created_at < :toExclusive");
            params.put("toExclusive", s.to().plusDays(1).atStartOfDay());
        }

        long total = jdbc.sql("SELECT COUNT(*) FROM stock_movements m" + where)
                .params(params)
                .query(Long.class)
                .single();

        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", s.size());
        pageParams.put("offset", (long) s.page() * s.size());

        List<MovementRow> rows = jdbc.sql(MOVEMENT_SELECT + where
                        + " ORDER BY m.created_at DESC, m.id DESC LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query(InventoryRepository::mapMovement)
                .list();

        return new MovementSearchResult(rows, total);
    }

    // ----------------------------------------------------------------- helpers

    private static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static StockRow mapStock(ResultSet rs, int rowNum) throws SQLException {
        return new StockRow(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("sku"),
                rs.getString("unit"),
                nullableLong(rs, "category_id"),
                rs.getString("category_name"),
                rs.getBigDecimal("min_stock_level"),
                rs.getBoolean("is_active"),
                rs.getBigDecimal("quantity"),
                rs.getBigDecimal("stock_value").setScale(2, RoundingMode.HALF_UP));
    }

    private static MovementRow mapMovement(ResultSet rs, int rowNum) throws SQLException {
        return new MovementRow(
                rs.getLong("id"),
                rs.getLong("product_id"),
                rs.getString("product_name"),
                rs.getString("sku"),
                rs.getLong("batch_id"),
                rs.getString("movement_type"),
                rs.getBigDecimal("quantity_change"),
                rs.getBigDecimal("unit_cost"),
                rs.getString("reason"),
                nullableLong(rs, "created_by_user_id"),
                rs.getString("created_by_name"),
                rs.getObject("created_at", LocalDateTime.class));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
