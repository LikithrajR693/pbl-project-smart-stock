package com.smartstock.product;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** Data shapes used by the product API. */
public final class ProductDtos {

    private ProductDtos() {
    }

    /**
     * Body for creating or editing a product.
     * The store is taken from the URL, never from the body.
     * The limits match the database columns (DECIMAL(12,2) prices, DECIMAL(14,3) quantity).
     */
    public record ProductRequest(
            @NotBlank @Size(max = 150) String name,
            @NotBlank @Size(max = 64) String sku,
            @NotBlank @Size(max = 20) String unit,
            @Positive Long categoryId,
            @Positive Long supplierId,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal purchasePrice,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal sellingPrice,
            @DecimalMin("0.000") @Digits(integer = 11, fraction = 3) BigDecimal minStockLevel,
            @Min(0) @Max(365) Integer leadTimeDays) {
    }

    /**
     * Product as returned by the API.
     * purchasePrice is null when the caller is not allowed to see cost prices (cashiers).
     * leadTimeDays is the product's own override; effectiveLeadTimeDays is the value the
     * system will actually use (own override, otherwise the supplier's default).
     */
    public record ProductResponse(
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
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
    }

    /** One page of search results. page is zero-based. */
    public record ProductPage(
            List<ProductResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages) {
    }

    /**
     * Search filters. q matches name or SKU (contains, case-insensitive).
     * active: true = active only, false = inactive only, null = both.
     * sort is one of: name, sku, sellingPrice, createdAt.
     */
    public record ProductSearch(
            String q,
            Long categoryId,
            Long supplierId,
            Boolean active,
            String sort,
            boolean ascending,
            int page,
            int size) {
    }
}
