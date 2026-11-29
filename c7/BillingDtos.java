package com.smartstock.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Data shapes used by the billing API.
 *
 * The client never sends prices, totals or tax: unit prices are read from the product,
 * tax comes from the store's configuration, and every total is calculated on the server.
 */
public final class BillingDtos {

    private BillingDtos() {
    }

    /** Must match sales_invoices.payment_method in the database. */
    public enum PaymentMethod { CASH, CARD, UPI, CREDIT, OTHER }

    // --------------------------------------------------------------- requests

    /** One product on the bill. discountAmount is an optional discount on this line. */
    public record InvoiceItemRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal discountAmount) {
    }

    /**
     * A bill. discountAmount is an optional discount on the whole bill (in addition to any
     * line discounts). A product may appear only once; combine quantities instead.
     */
    public record CreateInvoiceRequest(
            @Size(max = 120) String customerName,
            @Size(max = 20) String customerPhone,
            PaymentMethod paymentMethod,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal discountAmount,
            @NotEmpty @Size(max = 200) @Valid List<InvoiceItemRequest> items) {
    }

    // -------------------------------------------------------------- responses

    /**
     * One line of a saved invoice. discountAmount is the line's total discount: its own
     * discount plus its share of the bill-level discount, so that lineTotal values add up
     * to (subtotal - discount). costOfGoodsSold is null for callers who may not see costs.
     */
    public record InvoiceItemResponse(
            long id,
            long productId,
            String productName,
            String sku,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal discountAmount,
            BigDecimal lineTotal,
            BigDecimal costOfGoodsSold) {
    }

    /** total = subtotal - discountAmount + taxAmount. */
    public record InvoiceResponse(
            long id,
            String invoiceNumber,
            String status,
            OffsetDateTime invoiceDate,
            String customerName,
            String customerPhone,
            PaymentMethod paymentMethod,
            BigDecimal subtotalAmount,
            BigDecimal discountAmount,
            BigDecimal taxAmount,
            BigDecimal totalAmount,
            Long createdByUserId,
            String createdByName,
            List<InvoiceItemResponse> items) {
    }

    /**
     * Result of a create request. duplicate = true means this request repeated an earlier one
     * (same idempotency key): the original invoice is returned and no stock was deducted again.
     */
    public record CreatedInvoice(InvoiceResponse invoice, boolean duplicate) {
    }

    /** Invoice without its lines, for lists. */
    public record InvoiceSummary(
            long id,
            String invoiceNumber,
            String status,
            OffsetDateTime invoiceDate,
            String customerName,
            PaymentMethod paymentMethod,
            BigDecimal totalAmount,
            String createdByName) {
    }

    public record InvoicePage(
            List<InvoiceSummary> items,
            int page,
            int size,
            long totalItems,
            int totalPages) {
    }

    /** from / to are inclusive calendar dates (UTC). Both are optional. */
    public record InvoiceSearch(LocalDate from, LocalDate to, int page, int size) {
    }
}
