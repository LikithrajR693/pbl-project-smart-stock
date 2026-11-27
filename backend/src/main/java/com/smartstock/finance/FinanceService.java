package com.smartstock.finance;

import com.smartstock.finance.FinanceDtos.ExpenseCategory;
import com.smartstock.finance.FinanceDtos.ExpenseCategoryTotal;
import com.smartstock.finance.FinanceDtos.ExpensePage;
import com.smartstock.finance.FinanceDtos.ExpenseRequest;
import com.smartstock.finance.FinanceDtos.ExpenseResponse;
import com.smartstock.finance.FinanceDtos.ExpenseSearch;
import com.smartstock.finance.FinanceDtos.ProductProfitResponse;
import com.smartstock.finance.FinanceDtos.ProfitLossResponse;
import com.smartstock.finance.FinanceDtos.SalesMemo;
import com.smartstock.finance.FinanceRepository.ExpenseRow;
import com.smartstock.finance.FinanceRepository.StoreInfo;
import com.smartstock.finance.ProfitCalculator.ProductProfit;
import com.smartstock.finance.ProfitCalculator.ProductResult;
import com.smartstock.finance.ProfitCalculator.Report;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Profit and loss reports and operating expenses.
 *
 * Dates from the client are the SHOP's local dates. This class turns them into UTC time
 * bounds using the store's time zone, so a sale at 11:45 pm in India counts on the day the
 * owner saw it happen. All report queries run in one read-only transaction so the figures
 * come from the same snapshot of the data.
 *
 * WHO may call these methods (owner only) is decided in the controller.
 */
@Service
public class FinanceService {

    private static final int MAX_PERIOD_DAYS = 366;
    private static final int MAX_PAGE_SIZE = 100;

    private static final String BASIS =
            "Revenue is money for goods sold after discounts, excluding tax, minus returns. "
                    + "Cost of goods sold is the cost recorded when each sale was made. "
                    + "Gross profit = net revenue - cost of goods sold. "
                    + "Net profit = gross profit - stock write-offs (damaged and expired stock) "
                    + "- operating expenses. Tax collected is not revenue and is not part of profit.";

    private final FinanceRepository finance;

    public FinanceService(FinanceRepository finance) {
        this.finance = finance;
    }

    /** A report period: the shop's local dates plus the matching UTC time range. */
    private record Period(LocalDate from, LocalDate to, LocalDateTime fromUtc, LocalDateTime toUtcExclusive) {
    }

    // ================================================================== reports

    /** from / to default to the start of this month and today (shop time). */
    @Transactional(readOnly = true)
    public ProfitLossResponse profitLoss(long storeId, LocalDate from, LocalDate to) {
        StoreInfo store = store(storeId);
        Period period = period(store, from, to);

        List<ExpenseCategoryTotal> byCategory = finance.expenseTotalsByCategory(storeId, period.from(), period.to());
        BigDecimal expenses = byCategory.stream()
                .map(ExpenseCategoryTotal::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        Report report = ProfitCalculator.calculate(
                finance.salesByProduct(storeId, period.fromUtc(), period.toUtcExclusive()),
                finance.returnsByProduct(storeId, period.fromUtc(), period.toUtcExclusive()),
                finance.writeOffsByProduct(storeId, period.fromUtc(), period.toUtcExclusive()),
                expenses);
        SalesMemo memo = finance.salesMemo(storeId, period.fromUtc(), period.toUtcExclusive());

        return new ProfitLossResponse(period.from(), period.to(), store.currency(),
                report.summary(), memo, byCategory, BASIS);
    }

    /**
     * Product-wise profit and loss. Most profitable first, or biggest loss first when
     * ascending is true. result filters to PROFIT, LOSS or BREAK_EVEN products only.
     */
    @Transactional(readOnly = true)
    public ProductProfitResponse productProfit(long storeId, LocalDate from, LocalDate to,
                                               ProductResult result, boolean ascending) {
        StoreInfo store = store(storeId);
        Period period = period(store, from, to);

        Report report = ProfitCalculator.calculate(
                finance.salesByProduct(storeId, period.fromUtc(), period.toUtcExclusive()),
                finance.returnsByProduct(storeId, period.fromUtc(), period.toUtcExclusive()),
                finance.writeOffsByProduct(storeId, period.fromUtc(), period.toUtcExclusive()),
                null);

        List<ProductProfit> products = new ArrayList<>(report.products());
        if (result != null) {
            products.removeIf(p -> p.result() != result);
        }
        if (ascending) {
            Collections.reverse(products);
        }
        return new ProductProfitResponse(period.from(), period.to(), store.currency(), List.copyOf(products));
    }

    // ================================================================= expenses

    /** The expense date defaults to today (shop time) and cannot be in the future. */
    @Transactional
    public ExpenseResponse recordExpense(long storeId, long userId, ExpenseRequest r) {
        StoreInfo store = store(storeId);
        LocalDate today = LocalDate.now(zone(store));
        LocalDate date = r.expenseDate() != null ? r.expenseDate() : today;
        if (date.isAfter(today)) {
            throw badRequest("An expense cannot be dated in the future");
        }

        long id = finance.insertExpense(storeId, r.category().name(), r.description().trim(),
                r.amount().setScale(2), date, userId);
        return toResponse(loadExpense(storeId, id));
    }

    @Transactional(readOnly = true)
    public ExpenseResponse getExpense(long storeId, long expenseId) {
        return toResponse(loadExpense(storeId, expenseId));
    }

    @Transactional(readOnly = true)
    public ExpensePage listExpenses(long storeId, ExpenseSearch criteria) {
        if (criteria.from() != null && criteria.to() != null && criteria.to().isBefore(criteria.from())) {
            throw badRequest("'to' must not be before 'from'");
        }
        int size = Math.min(Math.max(criteria.size(), 1), MAX_PAGE_SIZE);
        int page = Math.max(criteria.page(), 0);
        ExpenseSearch safe = new ExpenseSearch(criteria.from(), criteria.to(), criteria.category(),
                criteria.includeVoided(), page, size);

        var result = finance.searchExpenses(storeId, safe);
        List<ExpenseResponse> items = result.rows().stream().map(FinanceService::toResponse).toList();
        int totalPages = (int) Math.ceil(result.totalItems() / (double) size);
        return new ExpensePage(items, page, size, result.totalItems(), totalPages);
    }

    /**
     * Entries are never edited or deleted. A wrong entry is voided with a reason (and the
     * correct one recorded again); voided entries are ignored in profit.
     */
    @Transactional
    public ExpenseResponse voidExpense(long storeId, long userId, long expenseId, String reason) {
        ExpenseRow existing = loadExpense(storeId, expenseId);
        if (existing.voidedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This expense is already voided");
        }
        if (finance.voidExpense(storeId, expenseId, userId, reason.trim()) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This expense could not be voided; please retry");
        }
        return toResponse(loadExpense(storeId, expenseId));
    }

    // ================================================================== helpers

    private StoreInfo store(long storeId) {
        return finance.findStore(storeId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Store not found"));
    }

    private ExpenseRow loadExpense(long storeId, long expenseId) {
        return finance.findExpense(storeId, expenseId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense not found"));
    }

    private static ZoneId zone(StoreInfo store) {
        try {
            return ZoneId.of(store.timezone());
        } catch (DateTimeException e) {
            return ZoneOffset.UTC;   // unknown time zone name in the store record: fall back to UTC
        }
    }

    /** Validates the dates and converts them to a UTC range (start inclusive, end exclusive). */
    private static Period period(StoreInfo store, LocalDate from, LocalDate to) {
        ZoneId zone = zone(store);
        LocalDate today = LocalDate.now(zone);
        LocalDate start = from != null ? from : today.withDayOfMonth(1);
        LocalDate end = to != null ? to : today;

        if (end.isBefore(start)) {
            throw badRequest("'to' must not be before 'from'");
        }
        if (ChronoUnit.DAYS.between(start, end) >= MAX_PERIOD_DAYS) {
            throw badRequest("The period is too long (maximum " + MAX_PERIOD_DAYS + " days)");
        }
        LocalDateTime fromUtc = start.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime toUtc = end.plusDays(1).atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        return new Period(start, end, fromUtc, toUtc);
    }

    private static ExpenseResponse toResponse(ExpenseRow row) {
        return new ExpenseResponse(
                row.id(),
                ExpenseCategory.valueOf(row.category()),
                row.description(),
                row.amount(),
                row.expenseDate(),
                row.voidedAt() != null,
                row.voidedAt() == null ? null : row.voidedAt().atOffset(ZoneOffset.UTC),
                row.voidedByName(),
                row.voidReason(),
                row.recordedByName(),
                row.recordedAt().atOffset(ZoneOffset.UTC));
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
