package com.smartstock.inventory;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.inventory.InventoryDtos.MovementResponse;
import com.smartstock.inventory.InventoryDtos.MovementSearch;
import com.smartstock.inventory.InventoryDtos.MovementType;
import com.smartstock.inventory.InventoryDtos.OpeningStockRequest;
import com.smartstock.inventory.InventoryDtos.PageResponse;
import com.smartstock.inventory.InventoryDtos.StockAdjustmentRequest;
import com.smartstock.inventory.InventoryDtos.StockChangeResult;
import com.smartstock.inventory.InventoryDtos.StockDecreaseRequest;
import com.smartstock.inventory.InventoryDtos.StockDetail;
import com.smartstock.inventory.InventoryDtos.StockIncreaseRequest;
import com.smartstock.inventory.InventoryDtos.StockSearch;
import com.smartstock.inventory.InventoryDtos.WriteOffRequest;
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
@RequestMapping("/api/stores/{storeId}")
public class InventoryController {

    private final InventoryService inventory;
    private final StoreAccessService access;

    public InventoryController(InventoryService inventory, StoreAccessService access) {
        this.inventory = inventory;
        this.access = access;
    }

    @GetMapping("/stock")
    public PageResponse<?> listStock(
            @PathVariable long storeId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(defaultValue = "false") boolean lowOnly,
            @RequestParam(defaultValue = "false") boolean includeInactive,
            @RequestParam(defaultValue = "name") String sort,
            @RequestParam(defaultValue = "true") boolean ascending,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return inventory.listStock(storeId,
                new StockSearch(q, categoryId, lowOnly, includeInactive, sort, ascending, page, size),
                caller.canViewCosts());
    }

    @GetMapping("/stock/{productId}")
    public StockDetail getStock(@PathVariable long storeId, @PathVariable long productId) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return inventory.getStock(storeId, productId, caller.canViewCosts());
    }

    @GetMapping("/stock/movements")
    public PageResponse<MovementResponse> listMovements(
            @PathVariable long storeId,
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) MovementType type,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.require(storeId, StoreRole.CASHIER);
        return inventory.listMovements(storeId, new MovementSearch(productId, type, from, to, page, size));
    }

    @PostMapping("/stock/opening")
    @ResponseStatus(HttpStatus.CREATED)
    public StockChangeResult openingStock(
            @PathVariable long storeId,
            @Valid @RequestBody OpeningStockRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return inventory.openingStock(storeId, caller.userId(), request);
    }

    @PostMapping("/stock/increase")
    public StockChangeResult increase(
            @PathVariable long storeId,
            @Valid @RequestBody StockIncreaseRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return inventory.increase(storeId, caller.userId(), request);
    }

    @PostMapping("/stock/decrease")
    public StockChangeResult decrease(
            @PathVariable long storeId,
            @Valid @RequestBody StockDecreaseRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return inventory.decrease(storeId, caller.userId(), request);
    }

    @PostMapping("/stock/write-off")
    public StockChangeResult writeOff(
            @PathVariable long storeId,
            @Valid @RequestBody WriteOffRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return inventory.writeOff(storeId, caller.userId(), request);
    }

    @PostMapping("/stock/adjust")
    public StockChangeResult adjust(
            @PathVariable long storeId,
            @Valid @RequestBody StockAdjustmentRequest request) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.MANAGER);
        return inventory.adjust(storeId, caller.userId(), request);
    }
}
