package com.smartstock.dashboard;

import com.smartstock.dashboard.DashboardDtos.AlertLevel;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StockAlertClassifierTest {

    @Test
    void classifiesOutOfStockAndLeadTimeRiskSeparately() {
        StockAlertClassifier.Result result = StockAlertClassifier.classify(List.of(
                new StockAlertClassifier.ProductStock(
                        1, "Out", "OUT", "unit", BigDecimal.ZERO, BigDecimal.ONE, 2, BigDecimal.ONE),
                new StockAlertClassifier.ProductStock(
                        2, "Risk", "RISK", "unit", new BigDecimal("2"), BigDecimal.ZERO, 3,
                        new BigDecimal("30"))), 30);

        assertEquals(AlertLevel.CRITICAL, result.critical().get(0).level());
        assertEquals("Out", result.critical().get(0).name());
        assertEquals(AlertLevel.CRITICAL, result.critical().get(1).level());
        assertEquals("Risk", result.critical().get(1).name());
    }
}
