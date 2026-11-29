package com.smartstock.market;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.market.MarketPriceDtos.ImportResponse;
import com.smartstock.market.MarketPriceDtos.ManualPriceRequest;
import com.smartstock.market.MarketPriceDtos.PriceSearchResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;

/**
 * Market price observations. Imports and manual entries are private to one store;
 * a store never sees another store's rows.
 *
 * Roles: OWNER and MANAGER import and enter prices; every role can search.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/market-prices")
public class MarketPriceController {

    private final MarketPriceService prices;
    private final StoreAccessService access;

    public MarketPriceController(MarketPriceService prices, StoreAccessService access) {
        this.prices = prices;
        this.access = access;
    }

    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportResponse importCsv(
            @PathVariable long storeId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceDetail", required = false) String sourceDetail,
            @RequestParam(value = "defaultUnit", defaultValue = "QUINTAL")
            MarketPriceRecord.PriceUnit defaultUnit) throws IOException {
        long userId = access.require(storeId, StoreRole.MANAGER).userId();
        return prices.importCsv(storeId, userId, file.getOriginalFilename(), sourceDetail,
                defaultUnit, file.getBytes());
    }

    @PostMapping("/manual")
    public ImportResponse addManual(
            @PathVariable long storeId,
            @Valid @RequestBody ManualPriceRequest request) {
        long userId = access.require(storeId, StoreRole.MANAGER).userId();
        return prices.addManual(storeId, userId, request);
    }

    @GetMapping
    public PriceSearchResponse search(
            @PathVariable long storeId,
            @RequestParam(required = false) String commodity,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String market,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        access.require(storeId, StoreRole.CASHIER);
        return prices.search(storeId, commodity, state, market, from, to, page, size);
    }
}
