package com.smartstock.finance;

import com.smartstock.finance.ProfitCalculator.ProductProfit;
import com.smartstock.finance.ProfitCalculator.Summary;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Data shapes for the financial reports and operating expenses.
 *
 * All dates in requests and responses are the SHOP's local calendar dates (using the
 * store's time zone), so "from 2026-11-01 to 2026-11-30" means the shop's own November.
 */
public final class FinanceDtos {

    private FinanceDtos() {
    }

    /** Must match operating_expenses.category in the database. */
    public enum ExpenseCategory {
        RENT, SALARIES, UTILITIES, TRANSPORT, MAINTENANCE, MARKETING, TAXES_AND_FEES, OTHER
    }

    // --------------------------------------------------------------- expenses

    /** expenseDate is the day the cost belongs to; it defaults to today (shop time). */
    public record ExpenseRequest(
            @NotNull ExpenseCategory category,
            @NotBlank @Size(max = 255) String description,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount,
            LocalDate expenseDate) {
    }

    /** Entries cannot be edited or deleted. A wrong entry is voided with a reason. */
    public record VoidExpenseRequest(@NotBlank @Size(max = 255) String reason) {
    }

    public record ExpenseResponse(
            long id,
            ExpenseCategory category,
            String description,
            BigDecimal amount,
            LocalDate expenseDate,
            boolean voided,
            OffsetDateTime voidedAt,
            String voidedByName,
            String voidReason,
            String recordedByName,
            OffsetDateTime recordedAt) {
    }

    /** Voided entries are hidden unless includeVoided is true. from / to are inclusive. */
    public record ExpenseSearch(
            LocalDate from,
            LocalDate to,
            ExpenseCategory category,
            boolean includeVoided,
            int page,
            int size) {
    }

    public record ExpensePage(
            List<ExpenseResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages) {
    }

    // ---------------------------------------------------------------- reports

    /** Active (not voided) expenses of one category in the period. */
    public record ExpenseCategoryTotal(ExpenseCategory category, BigDecimal amount) {
    }

    /**
     * Facts about the sales of the period that help to read the figures but are NOT part
     * of profit: tax collected belongs to the tax authority, and discounts are already
     * deducted from revenue.
     */
    public record SalesMemo(int invoiceCount, BigDecimal discountsGiven, BigDecimal taxCollected) {
    }

    /**
     * Profit and loss for a period. summary shows revenue, cost of goods sold, gross profit
     * and gross margin first, then write-offs and operating expenses, then net profit.
     * basis explains in words how the figures are defined.
     */
    public record ProfitLossResponse(
            LocalDate from,
            LocalDate to,
            String currency,
            Summary summary,
            SalesMemo memo,
            List<ExpenseCategoryTotal> operatingExpensesByCategory,
            String basis) {
    }

    /**
     * Product-wise profit and loss for a period, most profitable first.
     * result (PROFIT, LOSS or BREAK_EVEN) is judged after stock write-offs.
     */
    public record ProductProfitResponse(
            LocalDate from,
            LocalDate to,
            String currency,
            List<ProductProfit> products) {
    }
}
