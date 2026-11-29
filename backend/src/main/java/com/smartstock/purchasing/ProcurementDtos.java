package com.smartstock.purchasing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class ProcurementDtos {

    private ProcurementDtos() {
    }

    public record Point(LocalDate date, BigDecimal value, BigDecimal low, BigDecimal high) {
    }

    public record Recommendation(
            long productId,
            String name,
            String unit,
            BigDecimal currentStock,
            BigDecimal forecastUnits,
            Integer horizonDays,
            BigDecimal stockoutDays,
            LocalDate stockoutDate,
            BigDecimal marketPrice,
            String priceUnit,
            LocalDate priceDate,
            String trend,
            BigDecimal trendPercent,
            String priority,
            BigDecimal recommendedQuantity,
            LocalDate recommendedPurchaseDate,
            BigDecimal rapsScore,
            List<String> explanation) {
    }

    public record RecommendationDetail(
            long productId,
            String name,
            String unit,
            BigDecimal currentStock,
            BigDecimal forecastUnits,
            Integer horizonDays,
            BigDecimal stockoutDays,
            LocalDate stockoutDate,
            BigDecimal marketPrice,
            String priceUnit,
            LocalDate priceDate,
            String trend,
            BigDecimal trendPercent,
            String priority,
            BigDecimal recommendedQuantity,
            LocalDate recommendedPurchaseDate,
            BigDecimal rapsScore,
            List<String> explanation,
            List<Point> salesHistory,
            List<Point> demandForecast,
            List<Point> priceHistory,
            List<Point> priceForecast) {
    }
}
