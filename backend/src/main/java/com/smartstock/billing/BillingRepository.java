package com.smartstock.billing;

import com.smartstock.billing.BillingDtos.InvoiceItemResponse;
import com.smartstock.billing.BillingDtos.InvoiceResponse;
import com.smartstock.billing.BillingDtos.InvoiceSummary;
import com.smartstock.billing.BillingDtos.PaymentMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

@Repository
public class BillingRepository {

    private final JdbcClient jdbc;

    public BillingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record ProductSale(String name, String sku, BigDecimal sellingPrice) {
    }

    public record InvoiceSearchResult(List<InvoiceSummary> rows, long totalItems) {
    }

    public Optional<BigDecimal> lockStoreAndGetTaxRate(long storeId) {
        return jdbc.sql("SELECT tax_rate_percent FROM stores WHERE id = :storeId FOR UPDATE")
                .param("storeId", storeId)
                .query(BigDecimal.class)
                .optional();
    }

    public Optional<Long> findInvoiceIdByIdempotencyKey(long storeId, String key) {
        return jdbc.sql("""
                        SELECT id FROM sales_invoices
                        WHERE store_id = :storeId AND idempotency_key = :key
                        """)
                .param("storeId", storeId)
                .param("key", key)
                .query(Long.class)
                .optional();
    }

    public long nextInvoiceSequence(long storeId) {
        int updated = jdbc.sql("""
                        UPDATE stores SET invoice_sequence = invoice_sequence + 1
                        WHERE id = :storeId
                        """)
                .param("storeId", storeId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Could not reserve an invoice number");
        }
        return jdbc.sql("SELECT invoice_sequence FROM stores WHERE id = :storeId")
                .param("storeId", storeId)
                .query(Long.class)
                .single();
    }

    public ProductSale productForSale(long storeId, long productId) {
        return jdbc.sql("""
                        SELECT name, sku, selling_price
                        FROM products
                        WHERE id = :productId AND store_id = :storeId AND is_active = 1
                        """)
                .param("productId", productId)
                .param("storeId", storeId)
                .query((rs, n) -> new ProductSale(
                        rs.getString("name"), rs.getString("sku"), rs.getBigDecimal("selling_price")))
                .optional()
                .orElse(null);
    }

    public long insertInvoice(long storeId, String invoiceNumber, String idempotencyKey,
                              LocalDateTime invoiceDate, String customerName, String customerPhone,
                              PaymentMethod paymentMethod, BigDecimal subtotal, BigDecimal discount,
                              BigDecimal tax, BigDecimal total, long userId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO sales_invoices
                            (store_id, invoice_number, idempotency_key, status, invoice_date,
                             customer_name, customer_phone, payment_method, subtotal_amount,
                             discount_amount, tax_amount, total_amount, created_by_user_id)
                        VALUES
                            (:storeId, :invoiceNumber, :key, 'CONFIRMED', :invoiceDate,
                             :customerName, :customerPhone, :paymentMethod, :subtotal,
                             :discount, :tax, :total, :userId)
                        """)
                .param("storeId", storeId)
                .param("invoiceNumber", invoiceNumber)
                .param("key", idempotencyKey)
                .param("invoiceDate", invoiceDate)
                .param("customerName", customerName)
                .param("customerPhone", customerPhone)
                .param("paymentMethod", paymentMethod.name())
                .param("subtotal", subtotal)
                .param("discount", discount)
                .param("tax", tax)
                .param("total", total)
                .param("userId", userId)
                .update(keys);
        Number id = keys.getKey();
        if (id == null) {
            throw new IllegalStateException("Could not create invoice");
        }
        return id.longValue();
    }

    public long insertInvoiceItem(long storeId, long invoiceId, long productId, String name, String sku,
                                  BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount,
                                  BigDecimal costOfGoodsSold) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO sales_invoice_items
                            (store_id, sales_invoice_id, product_id, product_name, sku, quantity,
                             unit_price, discount_amount, cost_of_goods_sold)
                        VALUES
                            (:storeId, :invoiceId, :productId, :name, :sku, :quantity,
                             :unitPrice, :discount, :cost)
                        """)
                .param("storeId", storeId)
                .param("invoiceId", invoiceId)
                .param("productId", productId)
                .param("name", name)
                .param("sku", sku)
                .param("quantity", quantity)
                .param("unitPrice", unitPrice)
                .param("discount", discount)
                .param("cost", costOfGoodsSold)
                .update(keys);
        Number id = keys.getKey();
        if (id == null) {
            throw new IllegalStateException("Could not save an invoice item");
        }
        return id.longValue();
    }

    public long insertSaleMovement(long storeId, long productId, long batchId, long invoiceItemId,
                                   BigDecimal quantity, BigDecimal unitCost, long userId) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO stock_movements
                            (store_id, product_id, batch_id, sales_invoice_item_id, movement_type,
                             quantity_change, unit_cost, reason, created_by_user_id)
                        VALUES
                            (:storeId, :productId, :batchId, :itemId, 'SALE',
                             :quantity, :unitCost, 'Invoice sale', :userId)
                        """)
                .param("storeId", storeId)
                .param("productId", productId)
                .param("batchId", batchId)
                .param("itemId", invoiceItemId)
                .param("quantity", quantity.negate())
                .param("unitCost", unitCost)
                .param("userId", userId)
                .update(keys);
        Number id = keys.getKey();
        if (id == null) {
            throw new IllegalStateException("Could not record the sale in the stock ledger");
        }
        return id.longValue();
    }

    public Optional<InvoiceResponse> findInvoice(long storeId, long invoiceId, boolean includeCost) {
        Optional<InvoiceResponse> result = jdbc.sql("""
                        SELECT i.id, i.invoice_number, i.status, i.invoice_date, i.customer_name,
                               i.customer_phone, i.payment_method, i.subtotal_amount, i.discount_amount,
                               i.tax_amount, i.total_amount, i.created_by_user_id, u.full_name AS created_by_name
                        FROM sales_invoices i
                        JOIN users u ON u.id = i.created_by_user_id
                        WHERE i.store_id = :storeId AND i.id = :invoiceId
                        """)
                .param("storeId", storeId)
                .param("invoiceId", invoiceId)
                .query((rs, n) -> new InvoiceHeader(
                        rs.getLong("id"), rs.getString("invoice_number"), rs.getString("status"),
                        rs.getTimestamp("invoice_date").toLocalDateTime(),
                        rs.getString("customer_name"), rs.getString("customer_phone"),
                        PaymentMethod.valueOf(rs.getString("payment_method")),
                        rs.getBigDecimal("subtotal_amount"), rs.getBigDecimal("discount_amount"),
                        rs.getBigDecimal("tax_amount"), rs.getBigDecimal("total_amount"),
                        rs.getLong("created_by_user_id"), rs.getString("created_by_name")))
                .optional()
                .map(header -> new InvoiceResponse(
                        header.id(), header.invoiceNumber(), header.status(),
                        header.invoiceDate().atOffset(ZoneOffset.UTC), header.customerName(),
                        header.customerPhone(), header.paymentMethod(), header.subtotal(), header.discount(),
                        header.tax(), header.total(), header.userId(), header.userName(),
                        findInvoiceItems(storeId, invoiceId, includeCost)));
        return result;
    }

    public InvoiceSearchResult search(long storeId, LocalDate from, LocalDate to, int page, int size) {
        String dateFilter = """
                 AND (:fromDate IS NULL OR i.invoice_date >= :fromDate)
                 AND (:toExclusive IS NULL OR i.invoice_date < :toExclusive)
                """;
        long count = jdbc.sql("""
                        SELECT COUNT(*) FROM sales_invoices i
                        WHERE i.store_id = :storeId
                        """ + dateFilter)
                .param("storeId", storeId)
                .param("fromDate", from == null ? null : from.atStartOfDay())
                .param("toExclusive", to == null ? null : to.plusDays(1).atStartOfDay())
                .query(Long.class)
                .single();
        List<InvoiceSummary> rows = jdbc.sql("""
                        SELECT i.id, i.invoice_number, i.status, i.invoice_date, i.customer_name,
                               i.payment_method, i.total_amount, u.full_name AS created_by_name
                        FROM sales_invoices i
                        JOIN users u ON u.id = i.created_by_user_id
                        WHERE i.store_id = :storeId
                        """ + dateFilter + """
                        ORDER BY i.invoice_date DESC, i.id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("storeId", storeId)
                .param("fromDate", from == null ? null : from.atStartOfDay())
                .param("toExclusive", to == null ? null : to.plusDays(1).atStartOfDay())
                .param("limit", size)
                .param("offset", (long) page * size)
                .query((rs, n) -> new InvoiceSummary(
                        rs.getLong("id"), rs.getString("invoice_number"), rs.getString("status"),
                        rs.getTimestamp("invoice_date").toLocalDateTime().atOffset(ZoneOffset.UTC),
                        rs.getString("customer_name"),
                        PaymentMethod.valueOf(rs.getString("payment_method")),
                        rs.getBigDecimal("total_amount"), rs.getString("created_by_name")))
                .list();
        return new InvoiceSearchResult(rows, count);
    }

    private List<InvoiceItemResponse> findInvoiceItems(long storeId, long invoiceId, boolean includeCost) {
        return jdbc.sql("""
                        SELECT id, product_id, product_name, sku, quantity, unit_price,
                               discount_amount, line_total, cost_of_goods_sold
                        FROM sales_invoice_items
                        WHERE store_id = :storeId AND sales_invoice_id = :invoiceId
                        ORDER BY id
                        """)
                .param("storeId", storeId)
                .param("invoiceId", invoiceId)
                .query((rs, n) -> new InvoiceItemResponse(
                        rs.getLong("id"), rs.getLong("product_id"), rs.getString("product_name"),
                        rs.getString("sku"), rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_price"),
                        rs.getBigDecimal("discount_amount"), rs.getBigDecimal("line_total"),
                        includeCost ? rs.getBigDecimal("cost_of_goods_sold") : null))
                .list();
    }

    private record InvoiceHeader(
            long id, String invoiceNumber, String status, LocalDateTime invoiceDate,
            String customerName, String customerPhone, PaymentMethod paymentMethod,
            BigDecimal subtotal, BigDecimal discount, BigDecimal tax, BigDecimal total,
            Long userId, String userName) {
    }
}
