package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.DashboardSearchRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.PlatformDashboardResponse;
import com.shopmcp.order.dto.response.StoreDashboardResponse;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.DashboardSearchService;
import com.shopmcp.order.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/dashboard")
@Tag(name = "Dashboard", description = "Summary figures and search for store owners and administrators")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class DashboardController {

    private static final String FROM = "from";
    private static final String TO = "to";

    private final CurrentUserResolver currentUserResolver;
    private final DashboardService dashboardService;
    private final DashboardSearchService dashboardSearchService;

    public DashboardController(CurrentUserResolver currentUserResolver, DashboardService dashboardService,
                               DashboardSearchService dashboardSearchService) {
        this.currentUserResolver = currentUserResolver;
        this.dashboardService = dashboardService;
        this.dashboardSearchService = dashboardSearchService;
    }

    @GetMapping("/store")
    @Operation(summary = "My store dashboard",
            description = "Products, stock, sales and lines waiting to ship for the caller's own store. Sales cover "
                    + "from until to, by default the last 30 days.")
    public Mono<StoreDashboardResponse> store(@RequestParam(required = false) String from,
                                              @RequestParam(required = false) String to) {
        Instant fromInstant = QueryParams.instant(from, FROM);
        Instant toInstant = QueryParams.instant(to, TO);
        return currentUserResolver.currentUser()
                .flatMap(user -> dashboardService.store(user, fromInstant, toInstant));
    }

    @GetMapping("/platform")
    @Operation(summary = "Platform dashboard",
            description = "Users, vendors, products, stock, orders and sales of the whole shop. Each section needs "
                    + "its read permission. Period figures cover from until to, by default the last 30 days.")
    public Mono<PlatformDashboardResponse> platform(@RequestParam(required = false) String from,
                                                    @RequestParam(required = false) String to) {
        Instant fromInstant = QueryParams.instant(from, FROM);
        Instant toInstant = QueryParams.instant(to, TO);
        return currentUserResolver.currentUser()
                .flatMap(user -> dashboardService.platform(user, fromInstant, toInstant));
    }

    @PostMapping("/search")
    @Operation(summary = "Search orders, users or vendors",
            description = "One paged search for the platform dashboard. ORDERS filters by status, userId and "
                    + "vendorId; USERS by q, status and role; VENDORS by q and status. All types filter by "
                    + "creation time and need their read permission.")
    public Mono<PageResponse<Object>> search(@Valid @RequestBody DashboardSearchRequest request) {
        return currentUserResolver.currentUser()
                .flatMap(user -> dashboardSearchService.search(user, request));
    }
}
