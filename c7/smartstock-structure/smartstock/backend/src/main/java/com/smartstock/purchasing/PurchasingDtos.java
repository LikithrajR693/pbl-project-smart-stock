package com.smartstock.purchasing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Data shapes for suppliers, supplier prices, purchase orders and goods receipts.
 * The store always comes from the URL, never from a request body.
 */
public final class PurchasingDtos {

    private PurchasingDtos() {
    }

    /** Must match purchase_orders.status in the database. */
    public enum PurchaseOrderStatus { DRAFT, ORDERED, PARTIALLY_RECEIVED, RECEIVED, CANCELLED }

    // ================================================================ suppliers

    /** defaultLeadTimeDays is the usual delivery time; it defaults to 1 day when missing. */
    public record SupplierRequest(
            @NotBlank @Size(max = 150) String name,
            @Size(max = 120) String contactPerson,
            @Size(max = 20) String phone,
            @Email @Size(max = 254) String email,
            @Size(max = 255) String address,
            @Min(0) @Max(365) Integer defaultLeadTimeDays,
            @Size(max = 500) String notes) {
    }

    public record SupplierResponse(
            long id,
            String name,
            String contactPerson,
            String phone,
            String email,
            String address,
            int defaultLeadTimeDays,
            String notes,
            boolean active,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
    }

    /**
     * A price quoted by a supplier for a product. effectiveDate defaults to today; a future
     * date records a price that is not valid yet. Prices are never edited: record a new one.
     */
    public record SupplierPriceRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitPrice,
            LocalDate effectiveDate,
            @Size(max = 255) String note) {
    }

    public record SupplierPriceResponse(
            long id,
            long supplierId,
            long productId,
            String productName,
            String sku,
            BigDecimal unitPrice,
            LocalDate effectiveDate,
            String note,
            String recordedByName,
            OffsetDateTime recordedAt) {
    }

    // ========================================================== purchase orders

    /** unitPrice is optional: the supplier's current price (or the product's purchase price) is used. */
    public record PurchaseOrderItemRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitPrice) {
    }

    /**
     * Creating an order does NOT change stock; only receiving goods does.
     * placeOrder = false saves a draft (default is true: the order is sent to the supplier).
     * orderDate defaults to today. expectedDeliveryDate defaults to orderDate plus the
     * supplier's delivery time. taxAmount is the tax on the supplier's bill (default 0).
     * A product may appear only once.
     */
    public record CreatePurchaseOrderRequest(
            @NotNull @Positive Long supplierId,
            LocalDate orderDate,
            LocalDate expectedDeliveryDate,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal taxAmount,
            @Size(max = 500) String notes,
            Boolean placeOrder,
            @NotEmpty @Size(max = 200) @Valid List<PurchaseOrderItemRequest> items) {
    }

    /** quantityReceived is worked out from the stock received so far, never typed in. */
    public record PurchaseOrderItemResponse(
            long id,
            long productId,
            String productName,
            String sku,
            BigDecimal quantityOrdered,
            BigDecimal quantityReceived,
            BigDecimal quantityRemaining,
            BigDecimal unitPrice,
            BigDecimal lineTotal) {
    }

    /** total = subtotal + tax. */
    public record PurchaseOrderResponse(
            long id,
            String poNumber,
            PurchaseOrderStatus status,
            long supplierId,
            String supplierName,
            LocalDate orderDate,
            LocalDate expectedDeliveryDate,
            BigDecimal subtotalAmount,
            BigDecimal taxAmount,
            BigDecimal totalAmount,
            String notes,
            Long createdByUserId,
            String createdByName,
            OffsetDateTime createdAt,
            List<PurchaseOrderItemResponse> items,
            List<ReceiptResponse> receipts) {
    }

    /**
     * Result of a create request. duplicate = true means the same idempotency key was used
     * before: the original order is returned and nothing new was created.
     */
    public record CreatedPurchaseOrder(PurchaseOrderResponse order, boolean duplicate) {
    }

    public record PurchaseOrderSummary(
            long id,
            String poNumber,
            PurchaseOrderStatus status,
            long supplierId,
            String supplierName,
            LocalDate orderDate,
            LocalDate expectedDeliveryDate,
            BigDecimal totalAmount) {
    }

    public record PurchaseOrderPage(
            List<PurchaseOrderSummary> items,
            int page,
            int size,
            long totalItems,
            int totalPages) {
    }

    /** from / to are inclusive order dates. All filters are optional. */
    public record PurchaseOrderSearch(
            PurchaseOrderStatus status,
            Long supplierId,
            LocalDate from,
            LocalDate to,
            int page,
            int size) {
    }

    // ============================================================ goods receipts

    /**
     * One delivered line. purchaseOrderItemId is the line of the order being delivered.
     * unitCost is optional (defaults to the order's price) and is what stock is valued at.
     * Expiry and manufacturing dates are optional and stored on the new stock batch.
     */
    public record ReceiptItemRequest(
            @NotNull @Positive Long purchaseOrderItemId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost,
            @Size(max = 64) String batchCode,
            LocalDate manufacturedDate,
            LocalDate expiryDate) {
    }

    /**
     * A delivery against an order. It may cover only some lines, or only part of a line
     * (partial delivery). Stock increases only when this is recorded.
     */
    public record ReceiveGoodsRequest(
            @Size(max = 60) String supplierInvoiceNumber,
            @Size(max = 500) String notes,
            @NotEmpty @Size(max = 200) @Valid List<ReceiptItemRequest> items) {
    }

    public record ReceiptLineResponse(
            long purchaseOrderItemId,
            long productId,
            String productName,
            String sku,
            BigDecimal quantity,
            BigDecimal unitCost,
            long batchId,
            LocalDate expiryDate) {
    }

    public record ReceiptResponse(
            long id,
            String receiptNumber,
            long purchaseOrderId,
            OffsetDateTime receivedAt,
            String supplierInvoiceNumber,
            String notes,
            Long receivedByUserId,
            String receivedByName,
            List<ReceiptLineResponse> lines) {
    }

    /**
     * Result of a receive request. orderStatus is the order's status after this delivery
     * (PARTIALLY_RECEIVED or RECEIVED). duplicate = true means this repeated an earlier
     * request: nothing was added to stock again.
     */
    public record ReceivedGoods(ReceiptResponse receipt, PurchaseOrderStatus orderStatus, boolean duplicate) {
    }
}
