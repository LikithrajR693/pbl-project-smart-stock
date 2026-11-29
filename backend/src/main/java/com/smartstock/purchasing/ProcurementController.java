package com.smartstock.purchasing;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.purchasing.ProcurementDtos.Recommendation;
import com.smartstock.purchasing.ProcurementDtos.RecommendationDetail;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/stores/{storeId}/procurement/recommendations")
public class ProcurementController {

    private final ProcurementService procurement;
    private final StoreAccessService access;

    public ProcurementController(ProcurementService procurement, StoreAccessService access) {
        this.procurement = procurement;
        this.access = access;
    }

    @GetMapping
    public List<Recommendation> list(@PathVariable long storeId) {
        access.require(storeId, StoreRole.MANAGER);
        return procurement.recommendations(storeId);
    }

    @GetMapping("/{productId}")
    public RecommendationDetail detail(@PathVariable long storeId, @PathVariable long productId) {
        access.require(storeId, StoreRole.MANAGER);
        return procurement.detail(storeId, productId);
    }
}
