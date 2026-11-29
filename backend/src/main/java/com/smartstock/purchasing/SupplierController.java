package com.smartstock.purchasing;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.purchasing.PurchasingDtos.SupplierPriceRequest;
import com.smartstock.purchasing.PurchasingDtos.SupplierPriceResponse;
import com.smartstock.purchasing.PurchasingDtos.SupplierRequest;
import com.smartstock.purchasing.PurchasingDtos.SupplierResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/stores/{storeId}/suppliers")
public class SupplierController {

    private final SupplierService suppliers;
    private final StoreAccessService access;

    public SupplierController(SupplierService suppliers, StoreAccessService access) {
        this.suppliers = suppliers;
        this.access = access;
    }

    @GetMapping
    public List<SupplierResponse> list(
            @PathVariable long storeId,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.list(storeId, q, includeInactive);
    }

    @GetMapping("/{supplierId}")
    public SupplierResponse get(@PathVariable long storeId, @PathVariable long supplierId) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.get(storeId, supplierId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SupplierResponse create(
            @PathVariable long storeId,
            @Valid @RequestBody SupplierRequest request) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.create(storeId, request);
    }

    @PutMapping("/{supplierId}")
    public SupplierResponse update(
            @PathVariable long storeId,
            @PathVariable long supplierId,
            @Valid @RequestBody SupplierRequest request) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.update(storeId, supplierId, request);
    }

    @PostMapping("/{supplierId}/deactivate")
    public SupplierResponse deactivate(@PathVariable long storeId, @PathVariable long supplierId) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.deactivate(storeId, supplierId);
    }

    @GetMapping("/{supplierId}/prices")
    public List<SupplierPriceResponse> currentPrices(
            @PathVariable long storeId,
            @PathVariable long supplierId) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.currentPrices(storeId, supplierId);
    }

    @GetMapping("/{supplierId}/products/{productId}/prices")
    public List<SupplierPriceResponse> priceHistory(
            @PathVariable long storeId,
            @PathVariable long supplierId,
            @PathVariable long productId) {
        access.require(storeId, StoreRole.MANAGER);
        return suppliers.priceHistory(storeId, supplierId, productId);
    }

    @PostMapping("/{supplierId}/prices")
    @ResponseStatus(HttpStatus.CREATED)
    public SupplierPriceResponse recordPrice(
            @PathVariable long storeId,
            @PathVariable long supplierId,
            @Valid @RequestBody SupplierPriceRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return suppliers.recordPrice(storeId, supplierId, caller.userId(), request);
    }
}
