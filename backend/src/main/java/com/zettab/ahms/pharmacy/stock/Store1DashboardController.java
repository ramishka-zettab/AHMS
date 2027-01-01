package com.zettab.ahms.pharmacy.stock;

import com.zettab.ahms.security.AhmsPrincipal;
import com.zettab.ahms.security.StoreViewLog;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The Head Office store dashboard (AHMS-150). Read only; the store scope is checked in the service. */
@RestController
@RequestMapping("/api/v1/stores/store1/dashboard")
@PreAuthorize("hasPermission(null, 'store1.view')")
public class Store1DashboardController {

    private final Store1StockService service;
    private final StoreViewLog views;

    Store1DashboardController(Store1StockService service, StoreViewLog views) {
        this.service = service;
        this.views = views;
    }

    @GetMapping
    public Store1DashboardView dashboard(@AuthenticationPrincipal AhmsPrincipal principal,
            HttpServletRequest request) {
        Store1DashboardView view = service.dashboard(principal);
        views.viewed(principal, List.of(Store1StockService.STORE), "dashboard", request.getRemoteAddr());
        return view;
    }
}
