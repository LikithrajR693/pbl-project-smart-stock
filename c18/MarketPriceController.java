package com.smartstock.market;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.market.MarketPriceDtos.ImportResponse;
import com.smartstock.market.MarketPriceDtos.ManualPriceRequest;
import com.smartstock.market.MarketPriceDtos.PriceSearchResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/stores/{storeId}/market-prices")
public class MarketPriceController {

    private final MarketPriceService prices;
    private final StoreAccessService storeAccess;

    public MarketPriceController(MarketPriceService prices, StoreAccessService storeAccess) {
        this.prices = prices;
        this.storeAccess = storeAccess;
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@storeAccess.hasAnyRole(#storeId, 'OWNER', 'MANAGER')")
    public ImportResponse importCsv(
            @PathVariable long storeId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceDetail", required = false) String sourceDetail,
            @RequestParam(value = "defaultUnit", defaultValue = "QUINTAL")
            MarketPriceRecord.PriceUnit defaultUnit) throws IOException {
        return prices.importCsv(storeId, storeAccess.currentUserId(), file.getOriginalFilename(), sourceDetail,
                defaultUnit, file.getBytes());
    }

    @PostMapping("/manual")
    @PreAuthorize("@storeAccess.hasAnyRole(#storeId, 'OWNER', 'MANAGER')")
    public ImportResponse addManual(
            @PathVariable long storeId,
            @Valid @RequestBody ManualPriceRequest request) {
        return prices.addManual(storeId, storeAccess.currentUserId(), request);
    }

    @GetMapping
    @PreAuthorize("@storeAccess.hasAnyRole(#storeId, 'OWNER', 'MANAGER', 'CASHIER')")
    public PriceSearchResponse search(
            @PathVariable long storeId,
            @RequestParam(required = false) String commodity,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return prices.search(storeId, commodity, state, market, from, to, page, size);
    }
}
