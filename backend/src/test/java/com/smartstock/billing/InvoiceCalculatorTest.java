package com.smartstock.billing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InvoiceCalculatorTest {

    @Test
    void allocatesDiscountsAndCalculatesTaxAcrossLines() {
        InvoiceCalculator.Totals totals = InvoiceCalculator.calculate(
                List.of(
                        new InvoiceCalculator.LineInput(
                                new BigDecimal("2"), new BigDecimal("10"), new BigDecimal("1")),
                        new InvoiceCalculator.LineInput(
                                new BigDecimal("1"), new BigDecimal("20"), null)),
                new BigDecimal("3"),
                new BigDecimal("10"));

        assertEquals(new BigDecimal("40.00"), totals.subtotal());
        assertEquals(new BigDecimal("4.00"), totals.discount());
        assertEquals(new BigDecimal("3.60"), totals.tax());
        assertEquals(new BigDecimal("39.60"), totals.total());
        assertEquals(new BigDecimal("36.00"), totals.lines().stream()
                .map(InvoiceCalculator.LineResult::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void rejectsDiscountLargerThanLine() {
        assertThrows(IllegalArgumentException.class, () -> InvoiceCalculator.calculate(
                List.of(new InvoiceCalculator.LineInput(
                        BigDecimal.ONE, BigDecimal.ONE, new BigDecimal("1.01"))),
                null,
                null));
    }
}
