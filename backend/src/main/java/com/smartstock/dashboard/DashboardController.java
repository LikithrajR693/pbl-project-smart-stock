package com.smartstock.dashboard;

import com.smartstock.auth.StoreAccessService;
import com.smartstock.auth.StoreRole;
import com.smartstock.dashboard.DashboardDtos.DashboardResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stores/{storeId}/dashboard")
public class DashboardController {

    private final DashboardService dashboard;
    private final StoreAccessService access;

    public DashboardController(DashboardService dashboard, StoreAccessService access) {
        this.dashboard = dashboard;
        this.access = access;
    }

    @GetMapping
    public DashboardResponse get(
            @PathVariable long storeId,
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "8") int top) {
        StoreAccessService.Access caller = access.require(storeId, StoreRole.CASHIER);
        return dashboard.get(storeId, days, top, caller);
    }
}
