package com.smartstock.market;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class MarketPriceDtos {
    private MarketPriceDtos() {
    }

    public record ManualPriceRequest(
            @NotBlank @Size(max = 80) String commodity,
            @Size(max = 80) String variety,
            @Size(max = 40) String grade,
            @NotBlank @Size(max = 60) String state,
            @Size(max = 80) String district,
            @NotBlank @Size(max = 120) String market,
            @NotNull LocalDate observationDate,
            @NotNull @DecimalMin("0.01") BigDecimal minPrice,
            @NotNull @DecimalMin("0.01") BigDecimal maxPrice,
            @NotNull @DecimalMin("0.01") BigDecimal modalPrice,
            @NotNull MarketPriceRecord.PriceUnit unit,
            @NotBlank @Size(max = 255) String sourceDetail) {
    }

    public record MarketPriceResponse(
            long id,
            String commodity,
            String variety,
            String grade,
            String state,
            String district,
            String market,
            LocalDate observationDate,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            BigDecimal modalPrice,
            String unit,
            String currency,
            String source,
            String sourceDetail,
            LocalDate retrievedOn) {
    }

    public record RejectedRow(int line, String reason) {
    }

    public record ImportResponse(
            long importId,
            String status,
            int rowsRead,
            int rowsInserted,
            int rowsDuplicate,
            int rowsRejected,
            List<RejectedRow> rejectedSample,
            String fileName) {
    }

    public record PriceSearchResponse(
            List<MarketPriceResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages) {
    }
}
