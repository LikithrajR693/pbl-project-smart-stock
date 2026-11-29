package com.smartstock.finance;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.finance.FinanceDtos.ExpensePage;
import com.smartstock.finance.FinanceDtos.ExpenseRequest;
import com.smartstock.finance.FinanceDtos.ExpenseResponse;
import com.smartstock.finance.FinanceDtos.ExpenseSearch;
import com.smartstock.finance.FinanceDtos.ProductProfitResponse;
import com.smartstock.finance.FinanceDtos.ProfitLossResponse;
import com.smartstock.finance.FinanceDtos.VoidExpenseRequest;
import com.smartstock.finance.ProfitCalculator.ProductResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/stores/{storeId}/finance")
public class FinanceController {

    private final FinanceService finance;
    private final StoreAccessService access;

    public FinanceController(FinanceService finance, StoreAccessService access) {
        this.finance = finance;
        this.access = access;
    }

    @GetMapping("/profit-loss")
    public ProfitLossResponse profitLoss(
            @PathVariable long storeId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        access.require(storeId, StoreRole.OWNER);
        return finance.profitLoss(storeId, from, to);
    }

    @GetMapping("/product-profit")
    public ProductProfitResponse productProfit(
            @PathVariable long storeId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) ProductResult result,
            @RequestParam(defaultValue = "false") boolean ascending) {
        access.require(storeId, StoreRole.OWNER);
        return finance.productProfit(storeId, from, to, result, ascending);
    }

    @GetMapping("/expenses")
    public ExpensePage listExpenses(
            @PathVariable long storeId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) FinanceDtos.ExpenseCategory category,
            @RequestParam(defaultValue = "false") boolean includeVoided,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.require(storeId, StoreRole.OWNER);
        return finance.listExpenses(storeId,
                new ExpenseSearch(from, to, category, includeVoided, page, size));
    }

    @PostMapping("/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseResponse recordExpense(
            @PathVariable long storeId,
            @Valid @RequestBody ExpenseRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.OWNER);
        return finance.recordExpense(storeId, caller.userId(), request);
    }

    @GetMapping("/expenses/{expenseId}")
    public ExpenseResponse getExpense(@PathVariable long storeId, @PathVariable long expenseId) {
        access.require(storeId, StoreRole.OWNER);
        return finance.getExpense(storeId, expenseId);
    }

    @PostMapping("/expenses/{expenseId}/void")
    public ExpenseResponse voidExpense(
            @PathVariable long storeId,
            @PathVariable long expenseId,
            @Valid @RequestBody VoidExpenseRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.OWNER);
        return finance.voidExpense(storeId, caller.userId(), expenseId, request.reason());
    }
}
