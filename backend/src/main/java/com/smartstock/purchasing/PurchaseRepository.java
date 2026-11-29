package com.smartstock.purchasing;

import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderItemResponse;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderStatus;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderSummary;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderResponse;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderPage;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderSearch;
import com.smartstock.purchasing.PurchasingDtos.ReceiptLineResponse;
import com.smartstock.purchasing.PurchasingDtos.ReceiptResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Repository
public class PurchaseRepository {

    private final JdbcClient jdbc;

    public PurchaseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record SupplierInfo(String name, int defaultLeadTimeDays, boolean active) {
    }

    public record ProductInfo(String name, String sku, BigDecimal purchasePrice, boolean active) {
    }

    public record OrderLine(
            long id, long productId, String productName, String sku,
            BigDecimal ordered, BigDecimal received, BigDecimal unitPrice, BigDecimal lineTotal) {
        public BigDecimal remaining() {
            return ordered.subtract(received);
        }
    }

    public record LockedOrder(long id, long supplierId, PurchaseOrderStatus status) {
    }

    public record OrderPageRows(List<PurchaseOrderSummary> rows, long totalItems) {
    }

    public Optional<Long> findOrderIdByKey(long storeId, String key) {
        return jdbc.sql("SELECT id FROM purchase_orders WHERE store_id = :storeId AND idempotency_key = :key")
                .param("storeId", storeId).param("key", key)
                .query(Long.class).optional();
    }

    public Optional<Long> findReceiptIdByKey(long storeId, String key) {
        return jdbc.sql("SELECT id FROM purchase_receipts WHERE store_id = :storeId AND idempotency_key = :key")
                .param("storeId", storeId).param("key", key)
                .query(Long.class).optional();
    }

    public long nextOrderSequence(long storeId) {
        return incrementSequence(storeId, "purchase_order_sequence", "purchase order");
    }

    public long nextReceiptSequence(long storeId) {
        return incrementSequence(storeId, "receipt_sequence", "goods receipt");
    }

    private long incrementSequence(long storeId, String column, String label) {
        String sql = "UPDATE stores SET " + column + " = " + column + " + 1 WHERE id = :storeId";
        if (jdbc.sql(sql).param("storeId", storeId).update() != 1) {
            throw new IllegalStateException("Could not reserve a " + label + " number");
        }
        return jdbc.sql("SELECT " + column + " FROM stores WHERE id = :storeId")
                .param("storeId", storeId).query(Long.class).single();
    }

    public Optional<SupplierInfo> supplier(long storeId, long supplierId) {
        return jdbc.sql("""
                        SELECT name, default_lead_time_days, is_active FROM suppliers
                        WHERE id = :id AND store_id = :storeId
                        """)
                .param("id", supplierId).param("storeId", storeId)
                .query((rs, n) -> new SupplierInfo(rs.getString("name"),
                        rs.getInt("default_lead_time_days"), rs.getBoolean("is_active")))
                .optional();
    }

    public Optional<ProductInfo> product(long storeId, long productId) {
        return jdbc.sql("""
                        SELECT name, sku, purchase_price, is_active FROM products
                        WHERE id = :id AND store_id = :storeId
                        """)
                .param("id", productId).param("storeId", storeId)
                .query((rs, n) -> new ProductInfo(rs.getString("name"), rs.getString("sku"),
                        rs.getBigDecimal("purchase_price"), rs.getBoolean("is_active")))
                .optional();
    }

    public Optional<BigDecimal> currentSupplierPrice(
            long storeId, long supplierId, long productId, LocalDate onDate) {
        return jdbc.sql("""
                        SELECT unit_price FROM supplier_prices
                        WHERE store_id = :storeId AND supplier_id = :supplierId
                          AND product_id = :productId AND effective_date <= :onDate
                        ORDER BY effective_date DESC, id DESC
                        LIMIT 1
                        """)
                .param("storeId", storeId).param("supplierId", supplierId)
                .param("productId", productId).param("onDate", onDate)
                .query(BigDecimal.class).optional();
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

    public long insertOrder(
            long storeId, long supplierId, String number, String key, String status,
            LocalDate orderDate, LocalDate expectedDate, BigDecimal subtotal, BigDecimal tax,
            BigDecimal total, String notes, long userId) {
        return insert("""
                        INSERT INTO purchase_orders
                            (store_id, supplier_id, po_number, idempotency_key, status, order_date,
                             expected_delivery_date, subtotal_amount, tax_amount, total_amount,
                             notes, created_by_user_id)
                        VALUES
                            (:storeId, :supplierId, :number, :key, :status, :orderDate,
                             :expectedDate, :subtotal, :tax, :total, :notes, :userId)
                        """, statement -> statement
                .param("storeId", storeId).param("supplierId", supplierId)
                .param("number", number).param("key", key).param("status", status)
                .param("orderDate", orderDate).param("expectedDate", expectedDate)
                .param("subtotal", subtotal).param("tax", tax).param("total", total)
                .param("notes", notes).param("userId", userId));
    }

    public void insertOrderLine(long storeId, long orderId, long productId,
                                BigDecimal quantity, BigDecimal unitPrice) {
        jdbc.sql("""
                        INSERT INTO purchase_order_items
                            (store_id, purchase_order_id, product_id, quantity_ordered, unit_price)
                        VALUES (:storeId, :orderId, :productId, :quantity, :price)
                        """)
                .param("storeId", storeId).param("orderId", orderId).param("productId", productId)
                .param("quantity", quantity).param("price", unitPrice).update();
    }

    public Optional<LockedOrder> lockOrder(long storeId, long orderId) {
        return jdbc.sql("""
                        SELECT id, supplier_id, status FROM purchase_orders
                        WHERE id = :id AND store_id = :storeId FOR UPDATE
                        """)
                .param("id", orderId).param("storeId", storeId)
                .query((rs, n) -> new LockedOrder(rs.getLong("id"), rs.getLong("supplier_id"),
                        PurchaseOrderStatus.valueOf(rs.getString("status"))))
                .optional();
    }

    public List<OrderLine> orderLines(long storeId, long orderId) {
        return jdbc.sql("""
                        SELECT poi.id, poi.product_id, p.name, p.sku, poi.quantity_ordered,
                               COALESCE(received.quantity, 0) AS quantity_received,
                               poi.unit_price, poi.line_total
                        FROM purchase_order_items poi
                        JOIN products p ON p.id = poi.product_id AND p.store_id = poi.store_id
                        LEFT JOIN (
                            SELECT purchase_order_item_id, store_id, SUM(initial_quantity) AS quantity
                            FROM stock_batches
                            WHERE store_id = :storeId AND purchase_order_item_id IS NOT NULL
                            GROUP BY purchase_order_item_id, store_id
                        ) received ON received.purchase_order_item_id = poi.id
                                  AND received.store_id = poi.store_id
                        WHERE poi.store_id = :storeId AND poi.purchase_order_id = :orderId
                        ORDER BY poi.id
                        """)
                .param("storeId", storeId).param("orderId", orderId)
                .query((rs, n) -> new OrderLine(
                        rs.getLong("id"), rs.getLong("product_id"), rs.getString("name"),
                        rs.getString("sku"), rs.getBigDecimal("quantity_ordered"),
                        rs.getBigDecimal("quantity_received"), rs.getBigDecimal("unit_price"),
                        rs.getBigDecimal("line_total")))
                .list();
    }

    public long insertReceipt(long storeId, long supplierId, long orderId, String number, String key,
                              String supplierInvoice, String notes, long userId) {
        return insert("""
                        INSERT INTO purchase_receipts
                            (store_id, supplier_id, purchase_order_id, receipt_number, idempotency_key,
                             supplier_invoice_number, received_at, notes, received_by_user_id)
                        VALUES
                            (:storeId, :supplierId, :orderId, :number, :key,
                             :supplierInvoice, UTC_TIMESTAMP(), :notes, :userId)
                        """, statement -> statement
                .param("storeId", storeId).param("supplierId", supplierId).param("orderId", orderId)
                .param("number", number).param("key", key).param("supplierInvoice", supplierInvoice)
                .param("notes", notes).param("userId", userId));
    }

    public long insertReceiptBatch(long storeId, long productId, long receiptId, long orderItemId,
                                   String batchCode, BigDecimal unitCost, BigDecimal quantity,
                                   LocalDate manufacturedDate, LocalDate expiryDate) {
        return insert("""
                        INSERT INTO stock_batches
                            (store_id, product_id, source, purchase_receipt_id, purchase_order_item_id,
                             batch_code, unit_cost, initial_quantity, remaining_quantity, received_at,
                             manufactured_date, expiry_date)
                        VALUES
                            (:storeId, :productId, 'PURCHASE', :receiptId, :orderItemId,
                             :batchCode, :unitCost, :quantity, :quantity, UTC_TIMESTAMP(),
                             :manufacturedDate, :expiryDate)
                        """, statement -> statement
                .param("storeId", storeId).param("productId", productId).param("receiptId", receiptId)
                .param("orderItemId", orderItemId).param("batchCode", batchCode)
                .param("unitCost", unitCost).param("quantity", quantity)
                .param("manufacturedDate", manufacturedDate).param("expiryDate", expiryDate));
    }

    public long insertReceiptMovement(long storeId, long productId, long batchId,
                                      long receiptId, BigDecimal quantity, BigDecimal unitCost, long userId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO stock_movements
                            (store_id, product_id, batch_id, movement_type, quantity_change, unit_cost,
                             purchase_receipt_id, reason, created_by_user_id)
                        VALUES
                            (:storeId, :productId, :batchId, 'PURCHASE_RECEIPT', :quantity,
                             :unitCost, :receiptId, 'Goods receipt', :userId)
                        """)
                .param("storeId", storeId).param("productId", productId).param("batchId", batchId)
                .param("quantity", quantity).param("unitCost", unitCost)
                .param("receiptId", receiptId).param("userId", userId).update(keys);
        return requireKey(keys, "Could not record received stock");
    }

    public void updateOrderStatus(long storeId, long orderId, PurchaseOrderStatus status) {
        jdbc.sql("UPDATE purchase_orders SET status = :status WHERE id = :id AND store_id = :storeId")
                .param("status", status.name()).param("id", orderId).param("storeId", storeId).update();
    }

    public Optional<PurchaseOrderResponse> findOrder(long storeId, long orderId) {
        return jdbc.sql("""
                        SELECT po.id, po.po_number, po.status, po.supplier_id, s.name AS supplier_name,
                               po.order_date, po.expected_delivery_date, po.subtotal_amount,
                               po.tax_amount, po.total_amount, po.notes, po.created_by_user_id,
                               u.full_name AS created_by_name, po.created_at
                        FROM purchase_orders po
                        JOIN suppliers s ON s.id = po.supplier_id AND s.store_id = po.store_id
                        JOIN users u ON u.id = po.created_by_user_id
                        WHERE po.store_id = :storeId AND po.id = :orderId
                        """)
                .param("storeId", storeId).param("orderId", orderId)
                .query((rs, n) -> new OrderHeader(
                        rs.getLong("id"), rs.getString("po_number"),
                        PurchaseOrderStatus.valueOf(rs.getString("status")),
                        rs.getLong("supplier_id"), rs.getString("supplier_name"),
                        rs.getDate("order_date").toLocalDate(),
                        rs.getDate("expected_delivery_date") == null ? null
                                : rs.getDate("expected_delivery_date").toLocalDate(),
                        rs.getBigDecimal("subtotal_amount"), rs.getBigDecimal("tax_amount"),
                        rs.getBigDecimal("total_amount"), rs.getString("notes"),
                        rs.getObject("created_by_user_id", Long.class), rs.getString("created_by_name"),
                        rs.getTimestamp("created_at").toLocalDateTime()))
                .optional()
                .map(header -> new PurchaseOrderResponse(
                        header.id(), header.number(), header.status(), header.supplierId(), header.supplierName(),
                        header.orderDate(), header.expectedDate(), header.subtotal(), header.tax(), header.total(),
                        header.notes(), header.userId(), header.userName(),
                        header.createdAt().atOffset(ZoneOffset.UTC), orderItems(storeId, orderId),
                        receiptsForOrder(storeId, orderId)));
    }

    public OrderPageRows search(long storeId, PurchaseOrderSearch criteria, int page, int size) {
        String filters = """
                 AND (:status IS NULL OR po.status = :status)
                 AND (:supplierId IS NULL OR po.supplier_id = :supplierId)
                 AND (:fromDate IS NULL OR po.order_date >= :fromDate)
                 AND (:toDate IS NULL OR po.order_date <= :toDate)
                """;
        String status = criteria.status() == null ? null : criteria.status().name();
        long count = jdbc.sql("""
                        SELECT COUNT(*) FROM purchase_orders po
                        WHERE po.store_id = :storeId
                        """ + filters)
                .param("storeId", storeId).param("status", status).param("supplierId", criteria.supplierId())
                .param("fromDate", criteria.from()).param("toDate", criteria.to())
                .query(Long.class).single();
        List<PurchaseOrderSummary> rows = jdbc.sql("""
                        SELECT po.id, po.po_number, po.status, po.supplier_id, s.name AS supplier_name,
                               po.order_date, po.expected_delivery_date, po.total_amount
                        FROM purchase_orders po
                        JOIN suppliers s ON s.id = po.supplier_id AND s.store_id = po.store_id
                        WHERE po.store_id = :storeId
                        """ + filters + """
                        ORDER BY po.order_date DESC, po.id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("storeId", storeId).param("status", status).param("supplierId", criteria.supplierId())
                .param("fromDate", criteria.from()).param("toDate", criteria.to())
                .param("limit", size).param("offset", (long) page * size)
                .query((rs, n) -> new PurchaseOrderSummary(
                        rs.getLong("id"), rs.getString("po_number"),
                        PurchaseOrderStatus.valueOf(rs.getString("status")),
                        rs.getLong("supplier_id"), rs.getString("supplier_name"),
                        rs.getDate("order_date").toLocalDate(),
                        rs.getDate("expected_delivery_date") == null ? null
                                : rs.getDate("expected_delivery_date").toLocalDate(),
                        rs.getBigDecimal("total_amount")))
                .list();
        return new OrderPageRows(rows, count);
    }

    public Optional<PurchaseOrderStatus> status(long storeId, long orderId) {
        return jdbc.sql("SELECT status FROM purchase_orders WHERE store_id = :storeId AND id = :id")
                .param("storeId", storeId).param("id", orderId)
                .query((rs, n) -> PurchaseOrderStatus.valueOf(rs.getString("status"))).optional();
    }

    public Optional<ReceiptResponse> findReceipt(long storeId, long receiptId) {
        return jdbc.sql("""
                        SELECT id, receipt_number, purchase_order_id, received_at,
                               supplier_invoice_number, notes, received_by_user_id, u.full_name AS received_by_name
                        FROM purchase_receipts r JOIN users u ON u.id = r.received_by_user_id
                        WHERE r.store_id = :storeId AND r.id = :receiptId
                        """)
                .param("storeId", storeId).param("receiptId", receiptId)
                .query((rs, n) -> new ReceiptResponse(
                        rs.getLong("id"), rs.getString("receipt_number"), rs.getLong("purchase_order_id"),
                        rs.getTimestamp("received_at").toLocalDateTime().atOffset(ZoneOffset.UTC),
                        rs.getString("supplier_invoice_number"), rs.getString("notes"),
                        rs.getObject("received_by_user_id", Long.class), rs.getString("received_by_name"),
                        receiptLines(storeId, receiptId)))
                .optional();
    }

    private List<PurchaseOrderItemResponse> orderItems(long storeId, long orderId) {
        return orderLines(storeId, orderId).stream()
                .map(line -> new PurchaseOrderItemResponse(
                        line.id(), line.productId(), line.productName(), line.sku(),
                        line.ordered(), line.received(), line.remaining(), line.unitPrice(), line.lineTotal()))
                .toList();
    }

    private List<ReceiptResponse> receiptsForOrder(long storeId, long orderId) {
        List<Long> ids = jdbc.sql("""
                        SELECT id FROM purchase_receipts
                        WHERE store_id = :storeId AND purchase_order_id = :orderId ORDER BY received_at, id
                        """)
                .param("storeId", storeId).param("orderId", orderId).query(Long.class).list();
        return ids.stream().map(id -> findReceipt(storeId, id)
                .orElseThrow(() -> new IllegalStateException("Receipt disappeared while loading order"))).toList();
    }

    private List<ReceiptLineResponse> receiptLines(long storeId, long receiptId) {
        return jdbc.sql("""
                        SELECT b.purchase_order_item_id, b.product_id, p.name, p.sku,
                               b.initial_quantity, b.unit_cost, b.id AS batch_id, b.expiry_date
                        FROM stock_batches b
                        JOIN products p ON p.id = b.product_id AND p.store_id = b.store_id
                        WHERE b.store_id = :storeId AND b.purchase_receipt_id = :receiptId
                        ORDER BY b.id
                        """)
                .param("storeId", storeId).param("receiptId", receiptId)
                .query((rs, n) -> new ReceiptLineResponse(
                        rs.getLong("purchase_order_item_id"), rs.getLong("product_id"),
                        rs.getString("name"), rs.getString("sku"), rs.getBigDecimal("initial_quantity"),
                        rs.getBigDecimal("unit_cost"), rs.getLong("batch_id"),
                        rs.getDate("expiry_date") == null ? null : rs.getDate("expiry_date").toLocalDate()))
                .list();
    }

    private long insert(String sql, StatementBinder binder) {
        KeyHolder keys = new GeneratedKeyHolder();
        binder.bind(jdbc.sql(sql)).update(keys);
        return requireKey(keys, "Could not save purchasing record");
    }

    private static long requireKey(KeyHolder keys, String message) {
        Number id = keys.getKey();
        if (id == null) throw new IllegalStateException(message);
        return id.longValue();
    }

    @FunctionalInterface
    private interface StatementBinder {
        org.springframework.jdbc.core.simple.JdbcClient.StatementSpec bind(
                org.springframework.jdbc.core.simple.JdbcClient.StatementSpec statement);
    }

    private record OrderHeader(
            long id, String number, PurchaseOrderStatus status, long supplierId, String supplierName,
            LocalDate orderDate, LocalDate expectedDate, BigDecimal subtotal, BigDecimal tax, BigDecimal total,
            String notes, Long userId, String userName, LocalDateTime createdAt) {
    }
}
