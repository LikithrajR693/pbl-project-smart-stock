package com.smartstock.billing;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.billing.BillingDtos.CreateInvoiceRequest;
import com.smartstock.billing.BillingDtos.CreatedInvoice;
import com.smartstock.billing.BillingDtos.InvoicePage;
import com.smartstock.billing.BillingDtos.InvoiceResponse;
import com.smartstock.billing.BillingDtos.InvoiceSearch;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/stores/{storeId}/invoices")
public class BillingController {

    private final BillingService billing;
    private final StoreAccessService access;

    public BillingController(BillingService billing, StoreAccessService access) {
        this.billing = billing;
        this.access = access;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedInvoice create(
            @PathVariable long storeId,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody CreateInvoiceRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return billing.create(storeId, caller, request, key);
    }

    @GetMapping
    public InvoicePage search(
            @PathVariable long storeId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.require(storeId, StoreRole.CASHIER);
        return billing.search(storeId, new InvoiceSearch(from, to, page, size));
    }

    @GetMapping("/{invoiceId}")
    public InvoiceResponse get(@PathVariable long storeId, @PathVariable long invoiceId) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return billing.get(storeId, invoiceId, caller);
    }
}
