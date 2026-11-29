package com.smartstock.inventory;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Data shapes used by the inventory API.
 * Quantities use up to 3 decimals (DECIMAL(14,3)), unit costs up to 2 (DECIMAL(12,2)).
 */
public final class InventoryDtos {

    private InventoryDtos() {
    }

    // ------------------------------------------------------------------ enums

    /** Must match stock_movements.movement_type in the database. */
    public enum MovementType {
        OPENING_STOCK, PURCHASE_RECEIPT, SALE, SALE_CANCELLATION, SALES_RETURN,
        ADJUSTMENT_IN, ADJUSTMENT_OUT, DAMAGE, EXPIRED
    }

    /** Why stock is written off. */
    public enum WriteOffType { DAMAGE, EXPIRED }

    /** OUT_OF_STOCK: nothing left. LOW: at or below the minimum level. OK: above it. */
    public enum StockStatus { OUT_OF_STOCK, LOW, OK }

    // --------------------------------------------------------------- requests

    /** First stock recorded when the shop starts using SmartStock. */
    public record OpeningStockRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost,
            @Size(max = 64) String batchCode,
            LocalDate manufacturedDate,
            LocalDate expiryDate) {
    }

    /**
     * Manual increase (stock found, correction, gift ...). Purchases from suppliers
     * go through goods receipts instead. A written reason is mandatory.
     * unitCost is optional; the product's current purchase price is used when it is missing.
     */
    public record StockIncreaseRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost,
            @Size(max = 64) String batchCode,
            LocalDate manufacturedDate,
            LocalDate expiryDate,
            @NotBlank @Size(max = 255) String reason) {
    }

    /**
     * Manual decrease. If batchId is missing, stock is taken from the batches that expire
     * first (then the oldest). A written reason is mandatory.
     */
    public record StockDecreaseRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @Positive Long batchId,
            @NotBlank @Size(max = 255) String reason) {
    }

    /** Damaged or expired stock removed from the shelf. type defaults to DAMAGE. */
    public record WriteOffRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
            @Positive Long batchId,
            WriteOffType type,
            @NotBlank @Size(max = 255) String reason) {
    }

    /**
     * Stock-count correction: the owner states how much is physically on the shelf and the
     * system creates the difference as an adjustment (in or out). unitCost is only used when
     * the count is higher than the system stock.
     */
    public record StockAdjustmentRequest(
            @NotNull @Positive Long productId,
            @NotNull @DecimalMin("0.000") @Digits(integer = 11, fraction = 3) BigDecimal countedQuantity,
            @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost,
            @NotBlank @Size(max = 255) String reason) {
    }

    // -------------------------------------------------------------- responses

    public record MovementResponse(
            long id,
            long productId,
            String productName,
            String sku,
            long batchId,
            MovementType type,
            BigDecimal quantityChange,
            BigDecimal unitCost,
            String reason,
            Long createdByUserId,
            String createdByName,
            OffsetDateTime createdAt) {
    }

    /** What a stock change did: quantity before and after, and the ledger rows it created. */
    public record StockChangeResult(
            long productId,
            String productName,
            BigDecimal previousQuantity,
            BigDecimal newQuantity,
            List<MovementResponse> movements) {
    }

    /**
     * Current stock of one product. stockValue (quantity x cost) is null for callers
     * who may not see cost prices.
     */
    public record StockItem(
            long productId,
            String name,
            String sku,
            String unit,
            Long categoryId,
            String categoryName,
            BigDecimal quantity,
            BigDecimal minStockLevel,
            StockStatus status,
            BigDecimal stockValue,
            boolean active) {
    }

    public record BatchResponse(
            long batchId,
            String source,
            String batchCode,
            BigDecimal unitCost,
            BigDecimal initialQuantity,
            BigDecimal remainingQuantity,
            OffsetDateTime receivedAt,
            LocalDate manufacturedDate,
            LocalDate expiryDate) {
    }

    public record StockDetail(StockItem stock, List<BatchResponse> batches) {
    }

    public record PageResponse<T>(
            List<T> items,
            int page,
            int size,
            long totalItems,
            int totalPages) {
    }

    // ---------------------------------------------------------------- filters

    /** sort is one of: name, sku, quantity. lowOnly also includes out-of-stock products. */
    public record StockSearch(
            String q,
            Long categoryId,
            boolean lowOnly,
            boolean includeInactive,
            String sort,
            boolean ascending,
            int page,
            int size) {
    }

    /** from / to are inclusive calendar dates (UTC). All filters are optional. */
    public record MovementSearch(
            Long productId,
            MovementType type,
            LocalDate from,
            LocalDate to,
            int page,
            int size) {
    }
}
