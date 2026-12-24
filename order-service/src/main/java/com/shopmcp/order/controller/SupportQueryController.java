package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.CreateSupportQueryRequest;
import com.shopmcp.order.dto.request.SupportMessageRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.SupportQueryResponse;
import com.shopmcp.order.entity.SupportQueryStatus;
import com.shopmcp.order.entity.SupportQueryType;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.SupportQueryService;
import com.shopmcp.order.web.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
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
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/support/queries")
@Tag(name = "Customer queries", description = "Questions and feedback from customers")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class SupportQueryController {

    private static final String QUERY_ID = "queryId";

    private final CurrentUserResolver currentUserResolver;
    private final SupportQueryService supportQueryService;

    public SupportQueryController(CurrentUserResolver currentUserResolver,
                                  SupportQueryService supportQueryService) {
        this.currentUserResolver = currentUserResolver;
        this.supportQueryService = supportQueryService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Send a query or feedback",
            description = "Optionally about one of the caller's own orders.")
    public Mono<SupportQueryResponse> open(@Valid @RequestBody CreateSupportQueryRequest request) {
        return currentUserResolver.currentUser().flatMap(user -> supportQueryService.open(user, request));
    }

    @GetMapping
    @Operation(summary = "List queries",
            description = "With support:manage, every query, also filtered by userId; otherwise the caller's own.")
    public Mono<PageResponse<SupportQueryResponse>> list(@RequestParam(required = false) String userId,
                                                         @RequestParam(required = false) String type,
                                                         @RequestParam(required = false) String status,
                                                         @RequestParam(required = false) Integer page,
                                                         @RequestParam(required = false) Integer size) {
        String userFilter = QueryParams.optionalUuid(userId, "userId");
        SupportQueryType typeFilter = QueryParams.enumValue(type, SupportQueryType.class, "type");
        SupportQueryStatus statusFilter = QueryParams.enumValue(status, SupportQueryStatus.class, "status");
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUser().flatMap(user ->
                supportQueryService.list(user, userFilter, typeFilter, statusFilter, pageQuery));
    }

    @GetMapping("/{queryId}")
    @Operation(summary = "Get a query with its messages")
    public Mono<SupportQueryResponse> get(@PathVariable String queryId) {
        String id = QueryParams.uuid(queryId, QUERY_ID);
        return currentUserResolver.currentUser().flatMap(user -> supportQueryService.get(user, id));
    }

    @PostMapping("/{queryId}/messages")
    @Operation(summary = "Reply to a query", description = "For the customer who opened it, or support:manage.")
    public Mono<SupportQueryResponse> reply(@PathVariable String queryId,
                                            @Valid @RequestBody SupportMessageRequest request) {
        String id = QueryParams.uuid(queryId, QUERY_ID);
        return currentUserResolver.currentUser()
                .flatMap(user -> supportQueryService.reply(user, id, request.message()));
    }

    @PostMapping("/{queryId}/close")
    @Operation(summary = "Close a query", description = "No more replies are possible after this.")
    public Mono<SupportQueryResponse> close(@PathVariable String queryId) {
        String id = QueryParams.uuid(queryId, QUERY_ID);
        return currentUserResolver.currentUser().flatMap(user -> supportQueryService.close(user, id));
    }
}
