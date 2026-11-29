package com.smartstock.product;

import com.smartstock.product.ProductDtos.ProductSearch;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * All SQL for the products table.
 * Every query filters on store_id, so one store can never read or change
 * another store's products even if a wrong id is supplied.
 */
@Repository
public class ProductRepository {

    /** Columns the API is allowed to sort by (API name -> SQL column). */
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "name", "p.name",
            "sku", "p.sku",
            "sellingPrice", "p.selling_price",
            "createdAt", "p.created_at");

    private static final String SELECT_PRODUCT = """
            SELECT p.id, p.name, p.sku, p.unit,
                   p.category_id, c.name AS category_name,
                   p.supplier_id, s.name AS supplier_name,
                   p.purchase_price, p.selling_price, p.min_stock_level,
                   p.lead_time_days,
                   COALESCE(p.lead_time_days, s.default_lead_time_days) AS effective_lead_time_days,
                   p.is_active, p.created_at, p.updated_at
            FROM products p
            LEFT JOIN product_categories c ON c.id = p.category_id AND c.store_id = p.store_id
            LEFT JOIN suppliers s ON s.id = p.supplier_id AND s.store_id = p.store_id
            """;

    private final JdbcClient jdbc;

    public ProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Values written to the products table (already validated and normalised). */
    public record ProductData(
            String name,
            String sku,
            String unit,
            Long categoryId,
            Long supplierId,
            BigDecimal purchasePrice,
            BigDecimal sellingPrice,
            BigDecimal minStockLevel,
            Integer leadTimeDays) {
    }

    /** A product row joined with its category and supplier names. */
    public record ProductRow(
            long id,
            String name,
            String sku,
            String unit,
            Long categoryId,
            String categoryName,
            Long supplierId,
            String supplierName,
            BigDecimal purchasePrice,
            BigDecimal sellingPrice,
            BigDecimal minStockLevel,
            Integer leadTimeDays,
            Integer effectiveLeadTimeDays,
            boolean active,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    /** Rows of one search page plus the total number of matching rows. */
    public record SearchResult(List<ProductRow> rows, long totalItems) {
    }

    public static boolean isSortable(String field) {
        return SORT_COLUMNS.containsKey(field);
    }

    // ------------------------------------------------------------------ writes

    public long insert(long storeId, ProductData d) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO products
                            (store_id, category_id, supplier_id, name, sku, unit,
                             purchase_price, selling_price, min_stock_level, lead_time_days)
                        VALUES
                            (:storeId, :categoryId, :supplierId, :name, :sku, :unit,
                             :purchasePrice, :sellingPrice, :minStockLevel, :leadTimeDays)
                        """)
                .param("storeId", storeId)
                .param("categoryId", d.categoryId())
                .param("supplierId", d.supplierId())
                .param("name", d.name())
                .param("sku", d.sku())
                .param("unit", d.unit())
                .param("purchasePrice", d.purchasePrice())
                .param("sellingPrice", d.sellingPrice())
                .param("minStockLevel", d.minStockLevel())
                .param("leadTimeDays", d.leadTimeDays())
                .update(keys);
        return keys.getKey().longValue();
    }

    /** Returns the number of rows matched (0 if the product is not in this store). */
    public int update(long storeId, long productId, ProductData d) {
        return jdbc.sql("""
                        UPDATE products
                        SET category_id = :categoryId, supplier_id = :supplierId,
                            name = :name, sku = :sku, unit = :unit,
                            purchase_price = :purchasePrice, selling_price = :sellingPrice,
                            min_stock_level = :minStockLevel, lead_time_days = :leadTimeDays
                        WHERE id = :id AND store_id = :storeId
                        """)
                .param("categoryId", d.categoryId())
                .param("supplierId", d.supplierId())
                .param("name", d.name())
                .param("sku", d.sku())
                .param("unit", d.unit())
                .param("purchasePrice", d.purchasePrice())
                .param("sellingPrice", d.sellingPrice())
                .param("minStockLevel", d.minStockLevel())
                .param("leadTimeDays", d.leadTimeDays())
                .param("id", productId)
                .param("storeId", storeId)
                .update();
    }

    /** Soft delete / restore. Products are never physically deleted. */
    public int setActive(long storeId, long productId, boolean active) {
        return jdbc.sql("UPDATE products SET is_active = :active WHERE id = :id AND store_id = :storeId")
                .param("active", active)
                .param("id", productId)
                .param("storeId", storeId)
                .update();
    }

    // ------------------------------------------------------------------- reads

    public Optional<ProductRow> findById(long storeId, long productId) {
        return jdbc.sql(SELECT_PRODUCT + " WHERE p.id = :id AND p.store_id = :storeId")
                .param("id", productId)
                .param("storeId", storeId)
                .query(ProductRepository::mapRow)
                .optional();
    }

    public SearchResult search(long storeId, ProductSearch s) {
        StringBuilder where = new StringBuilder(" WHERE p.store_id = :storeId");
        Map<String, Object> params = new HashMap<>();
        params.put("storeId", storeId);

        if (s.q() != null && !s.q().isBlank()) {
            where.append(" AND (p.name LIKE :q ESCAPE '!' OR p.sku LIKE :q ESCAPE '!')");
            params.put("q", "%" + escapeLike(s.q().trim()) + "%");
        }
        if (s.categoryId() != null) {
            where.append(" AND p.category_id = :categoryId");
            params.put("categoryId", s.categoryId());
        }
        if (s.supplierId() != null) {
            where.append(" AND p.supplier_id = :supplierId");
            params.put("supplierId", s.supplierId());
        }
        if (s.active() != null) {
            where.append(" AND p.is_active = :active");
            params.put("active", s.active());
        }

        long total = jdbc.sql("SELECT COUNT(*) FROM products p" + where)
                .params(params)
                .query(Long.class)
                .single();

        // The sort column comes from a fixed whitelist, never straight from the request.
        String column = SORT_COLUMNS.getOrDefault(s.sort(), "p.name");
        String direction = s.ascending() ? "ASC" : "DESC";

        Map<String, Object> pageParams = new HashMap<>(params);
        pageParams.put("limit", s.size());
        pageParams.put("offset", (long) s.page() * s.size());

        List<ProductRow> rows = jdbc.sql(SELECT_PRODUCT + where
                        + " ORDER BY " + column + " " + direction + ", p.id ASC"
                        + " LIMIT :limit OFFSET :offset")
                .params(pageParams)
                .query(ProductRepository::mapRow)
                .list();

        return new SearchResult(rows, total);
    }

    /** Empty if the category is not in this store; otherwise whether it is active. */
    public Optional<Boolean> categoryActive(long storeId, long categoryId) {
        return jdbc.sql("SELECT is_active FROM product_categories WHERE id = :id AND store_id = :storeId")
                .param("id", categoryId)
                .param("storeId", storeId)
                .query(Boolean.class)
                .optional();
    }

    /** Empty if the supplier is not in this store; otherwise whether it is active. */
    public Optional<Boolean> supplierActive(long storeId, long supplierId) {
        return jdbc.sql("SELECT is_active FROM suppliers WHERE id = :id AND store_id = :storeId")
                .param("id", supplierId)
                .param("storeId", storeId)
                .query(Boolean.class)
                .optional();
    }

    // ----------------------------------------------------------------- helpers

    /** Escapes LIKE wildcards so a search for "50%" matches the text, not everything. */
    private static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static ProductRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ProductRow(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("sku"),
                rs.getString("unit"),
                nullableLong(rs, "category_id"),
                rs.getString("category_name"),
                nullableLong(rs, "supplier_id"),
                rs.getString("supplier_name"),
                rs.getBigDecimal("purchase_price"),
                rs.getBigDecimal("selling_price"),
                rs.getBigDecimal("min_stock_level"),
                nullableInt(rs, "lead_time_days"),
                nullableInt(rs, "effective_lead_time_days"),
                rs.getBoolean("is_active"),
                rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("updated_at", LocalDateTime.class));
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
