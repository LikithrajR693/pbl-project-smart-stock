package com.smartstock.purchasing;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * All SQL for suppliers and supplier prices. Every query filters on store_id.
 *
 * Supplier prices are an append-only history (the database blocks UPDATE and DELETE).
 * "Current price" means the newest row whose effective date has arrived.
 */
@Repository
public class SupplierRepository {

    private static final String SELECT_SUPPLIER = """
            SELECT id, name, contact_person, phone, email, address, default_lead_time_days,
                   notes, is_active, created_at, updated_at
            FROM suppliers
            """;

    private static final String SELECT_PRICE = """
            SELECT sp.id, sp.supplier_id, sp.product_id, p.name AS product_name, p.sku,
                   sp.unit_price, sp.effective_date, sp.note,
                   u.full_name AS recorded_by_name, sp.created_at
            FROM supplier_prices sp
            JOIN products p ON p.id = sp.product_id AND p.store_id = sp.store_id
            JOIN users u ON u.id = sp.recorded_by_user_id
            """;

    private final JdbcClient jdbc;

    public SupplierRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ----------------------------------------------------------------- records

    /** Values written to the suppliers table (already validated and normalised). */
    public record SupplierData(
            String name,
            String contactPerson,
            String phone,
            String email,
            String address,
            int defaultLeadTimeDays,
            String notes) {
    }

    public record SupplierRow(
            long id,
            String name,
            String contactPerson,
            String phone,
            String email,
            String address,
            int defaultLeadTimeDays,
            String notes,
            boolean active,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    public record PriceRow(
            long id,
            long supplierId,
            long productId,
            String productName,
            String sku,
            BigDecimal unitPrice,
            LocalDate effectiveDate,
            String note,
            String recordedByName,
            LocalDateTime recordedAt) {
    }

    // --------------------------------------------------------------- suppliers

    public long insert(long storeId, SupplierData d) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO suppliers
                            (store_id, name, contact_person, phone, email, address,
                             default_lead_time_days, notes)
                        VALUES
                            (:storeId, :name, :contactPerson, :phone, :email, :address,
                             :leadTime, :notes)
                        """)
                .param("storeId", storeId)
                .param("name", d.name())
                .param("contactPerson", d.contactPerson())
                .param("phone", d.phone())
                .param("email", d.email())
                .param("address", d.address())
                .param("leadTime", d.defaultLeadTimeDays())
                .param("notes", d.notes())
                .update(keys);
        return keys.getKey().longValue();
    }

    /** Returns the number of rows matched (0 if the supplier is not in this store). */
    public int update(long storeId, long supplierId, SupplierData d) {
        return jdbc.sql("""
                        UPDATE suppliers
                        SET name = :name, contact_person = :contactPerson, phone = :phone,
                            email = :email, address = :address,
                            default_lead_time_days = :leadTime, notes = :notes
                        WHERE id = :id AND store_id = :storeId
                        """)
                .param("name", d.name())
                .param("contactPerson", d.contactPerson())
                .param("phone", d.phone())
                .param("email", d.email())
                .param("address", d.address())
                .param("leadTime", d.defaultLeadTimeDays())
                .param("notes", d.notes())
                .param("id", supplierId)
                .param("storeId", storeId)
                .update();
    }

    /** Soft delete / restore. Suppliers are never physically deleted. */
    public int setActive(long storeId, long supplierId, boolean active) {
        return jdbc.sql("UPDATE suppliers SET is_active = :active WHERE id = :id AND store_id = :storeId")
                .param("active", active)
                .param("id", supplierId)
                .param("storeId", storeId)
                .update();
    }

    public Optional<SupplierRow> findById(long storeId, long supplierId) {
        return jdbc.sql(SELECT_SUPPLIER + " WHERE id = :id AND store_id = :storeId")
                .param("id", supplierId)
                .param("storeId", storeId)
                .query(SupplierRepository::mapSupplier)
                .optional();
    }

    /** Suppliers are few per shop, so the list is not paged. q matches name or contact person. */
    public List<SupplierRow> list(long storeId, String q, boolean includeInactive) {
        StringBuilder where = new StringBuilder(" WHERE store_id = :storeId");
        Map<String, Object> params = new HashMap<>();
        params.put("storeId", storeId);
        if (!includeInactive) {
            where.append(" AND is_active = 1");
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (name LIKE :q ESCAPE '!' OR contact_person LIKE :q ESCAPE '!')");
            params.put("q", "%" + escapeLike(q.trim()) + "%");
        }
        return jdbc.sql(SELECT_SUPPLIER + where + " ORDER BY name ASC, id ASC")
                .params(params)
                .query(SupplierRepository::mapSupplier)
                .list();
    }

    // ------------------------------------------------------------------ prices

    public long insertPrice(long storeId, long supplierId, long productId, BigDecimal unitPrice,
                            LocalDate effectiveDate, String note, long userId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO supplier_prices
                            (store_id, supplier_id, product_id, unit_price, effective_date,
                             note, recorded_by_user_id)
                        VALUES
                            (:storeId, :supplierId, :productId, :unitPrice, :effectiveDate,
                             :note, :userId)
                        """)
                .param("storeId", storeId)
                .param("supplierId", supplierId)
                .param("productId", productId)
                .param("unitPrice", unitPrice)
                .param("effectiveDate", effectiveDate)
                .param("note", note)
                .param("userId", userId)
                .update(keys);
        return keys.getKey().longValue();
    }

    public Optional<PriceRow> findPrice(long storeId, long priceId) {
        return jdbc.sql(SELECT_PRICE + " WHERE sp.id = :id AND sp.store_id = :storeId")
                .param("id", priceId)
                .param("storeId", storeId)
                .query(SupplierRepository::mapPrice)
                .optional();
    }

    public LocalDate storeToday(long storeId) {
        return jdbc.sql("SELECT timezone FROM stores WHERE id = :storeId")
                .param("storeId", storeId)
                .query((rs, n) -> {
                    try {
                        return LocalDate.now(ZoneId.of(rs.getString("timezone")));
                    } catch (DateTimeException e) {
                        throw new IllegalStateException("Store has an invalid time zone configuration", e);
                    }
                })
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
    }

    /** The price currently in force for each product this supplier has quoted (future-dated prices are ignored). */
    public List<PriceRow> currentPrices(long storeId, long supplierId) {
        return jdbc.sql(SELECT_PRICE + """
                         WHERE sp.store_id = :storeId AND sp.supplier_id = :supplierId
                           AND sp.id = (
                               SELECT sp2.id FROM supplier_prices sp2
                               WHERE sp2.store_id = sp.store_id
                                 AND sp2.supplier_id = sp.supplier_id
                                 AND sp2.product_id = sp.product_id
                                 AND sp2.effective_date <= :today
                               ORDER BY sp2.effective_date DESC, sp2.id DESC
                               LIMIT 1)
                         ORDER BY p.name ASC, p.id ASC
                        """)
                .param("storeId", storeId)
                .param("supplierId", supplierId)
                .param("today", storeToday(storeId))
                .query(SupplierRepository::mapPrice)
                .list();
    }

    /** Every price this supplier has quoted for one product, newest first. */
    public List<PriceRow> priceHistory(long storeId, long supplierId, long productId) {
        return jdbc.sql(SELECT_PRICE + """
                         WHERE sp.store_id = :storeId AND sp.supplier_id = :supplierId
                           AND sp.product_id = :productId
                         ORDER BY sp.effective_date DESC, sp.id DESC
                        """)
                .param("storeId", storeId)
                .param("supplierId", supplierId)
                .param("productId", productId)
                .query(SupplierRepository::mapPrice)
                .list();
    }

    /** The price in force today for one supplier and product, if the supplier has quoted one. */
    public Optional<BigDecimal> currentPrice(long storeId, long supplierId, long productId) {
        return jdbc.sql("""
                        SELECT unit_price FROM supplier_prices
                        WHERE store_id = :storeId AND supplier_id = :supplierId AND product_id = :productId
                          AND effective_date <= :today
                        ORDER BY effective_date DESC, id DESC
                        LIMIT 1
                        """)
                .param("storeId", storeId)
                .param("supplierId", supplierId)
                .param("productId", productId)
                .param("today", storeToday(storeId))
                .query(BigDecimal.class)
                .optional();
    }

    /** Empty if the product is not in this store; otherwise whether it is active. */
    public Optional<Boolean> productActive(long storeId, long productId) {
        return jdbc.sql("SELECT is_active FROM products WHERE id = :id AND store_id = :storeId")
                .param("id", productId)
                .param("storeId", storeId)
                .query(Boolean.class)
                .optional();
    }

    // ----------------------------------------------------------------- helpers

    private static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static SupplierRow mapSupplier(ResultSet rs, int rowNum) throws SQLException {
        return new SupplierRow(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("contact_person"),
                rs.getString("phone"),
                rs.getString("email"),
                rs.getString("address"),
                rs.getInt("default_lead_time_days"),
                rs.getString("notes"),
                rs.getBoolean("is_active"),
                rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("updated_at", LocalDateTime.class));
    }

    private static PriceRow mapPrice(ResultSet rs, int rowNum) throws SQLException {
        return new PriceRow(
                rs.getLong("id"),
                rs.getLong("supplier_id"),
                rs.getLong("product_id"),
                rs.getString("product_name"),
                rs.getString("sku"),
                rs.getBigDecimal("unit_price"),
                rs.getObject("effective_date", LocalDate.class),
                rs.getString("note"),
                rs.getString("recorded_by_name"),
                rs.getObject("created_at", LocalDateTime.class));
    }
}
