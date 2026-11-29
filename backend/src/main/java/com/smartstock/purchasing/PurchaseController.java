package com.smartstock.purchasing;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.purchasing.PurchasingDtos.CreatePurchaseOrderRequest;
import com.smartstock.purchasing.PurchasingDtos.CreatedPurchaseOrder;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderPage;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderResponse;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderSearch;
import com.smartstock.purchasing.PurchasingDtos.PurchaseOrderStatus;
import com.smartstock.purchasing.PurchasingDtos.ReceiveGoodsRequest;
import com.smartstock.purchasing.PurchasingDtos.ReceivedGoods;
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
@RequestMapping("/api/stores/{storeId}/purchase-orders")
public class PurchaseController {

    private final PurchaseService purchases;
    private final StoreAccessService access;

    public PurchaseController(PurchaseService purchases, StoreAccessService access) {
        this.purchases = purchases;
        this.access = access;
    }

    @GetMapping
    public PurchaseOrderPage search(
            @PathVariable long storeId,
            @RequestParam(required = false) PurchaseOrderStatus status,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.require(storeId, StoreRole.MANAGER);
        return purchases.search(storeId, new PurchaseOrderSearch(status, supplierId, from, to, page, size));
    }

    @GetMapping("/{orderId}")
    public PurchaseOrderResponse get(@PathVariable long storeId, @PathVariable long orderId) {
        access.require(storeId, StoreRole.MANAGER);
        return purchases.get(storeId, orderId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedPurchaseOrder create(
            @PathVariable long storeId,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody CreatePurchaseOrderRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return purchases.create(storeId, caller, request, key);
    }

    @PostMapping("/{orderId}/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    public ReceivedGoods receive(
            @PathVariable long storeId,
            @PathVariable long orderId,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody ReceiveGoodsRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return purchases.receive(storeId, orderId, caller, request, key);
    }
}
