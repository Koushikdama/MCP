package com.shopmcp.order.controller;

import com.shopmcp.order.config.OpenApiConfig;
import com.shopmcp.order.dto.request.AcceptReturnRequest;
import com.shopmcp.order.dto.request.CreateReturnRequest;
import com.shopmcp.order.dto.request.RejectReturnRequest;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.ReturnResponse;
import com.shopmcp.order.entity.ReturnStatus;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.security.CurrentUserResolver;
import com.shopmcp.order.service.ReturnScope;
import com.shopmcp.order.service.ReturnService;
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
@RequestMapping("/api/returns")
@Tag(name = "Returns", description = "Returns of delivered items")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class ReturnController {

    private static final String RETURN_ID = "returnId";

    private final CurrentUserResolver currentUserResolver;
    private final ReturnService returnService;

    public ReturnController(CurrentUserResolver currentUserResolver, ReturnService returnService) {
        this.currentUserResolver = currentUserResolver;
        this.returnService = returnService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Ask to return an item",
            description = "For a delivered item of the caller's own order, within the return period.")
    public Mono<ReturnResponse> request(@Valid @RequestBody CreateReturnRequest request) {
        return currentUserResolver.currentUser().flatMap(user -> returnService.request(user, request));
    }

    @GetMapping
    @Operation(summary = "List returns",
            description = "scope MINE (default) lists the caller's own returns, MY_STORE those of the caller's shop, "
                    + "ALL every return and needs orders:read. vendorId only filters scope ALL.")
    public Mono<PageResponse<ReturnResponse>> list(@RequestParam(required = false) String scope,
                                                   @RequestParam(required = false) String vendorId,
                                                   @RequestParam(required = false) String status,
                                                   @RequestParam(required = false) Integer page,
                                                   @RequestParam(required = false) Integer size) {
        ReturnScope requested = QueryParams.enumValue(scope, ReturnScope.class, "scope");
        ReturnScope returnScope = requested == null ? ReturnScope.MINE : requested;
        String vendorFilter = QueryParams.optionalUuid(vendorId, "vendorId");
        if (vendorFilter != null && returnScope != ReturnScope.ALL) {
            throw new ValidationException("vendorId", "can only be used with scope ALL", vendorId);
        }
        ReturnStatus statusFilter = QueryParams.enumValue(status, ReturnStatus.class, "status");
        PageQuery pageQuery = PageQuery.of(page, size);
        return currentUserResolver.currentUser()
                .flatMap(user -> returnService.list(user, returnScope, vendorFilter, statusFilter, pageQuery));
    }

    @GetMapping("/{returnId}")
    @Operation(summary = "Get a return", description = "For the customer, the shop that sold the item, or orders:read.")
    public Mono<ReturnResponse> get(@PathVariable String returnId) {
        String id = QueryParams.uuid(returnId, RETURN_ID);
        return currentUserResolver.currentUser().flatMap(user -> returnService.get(user, id));
    }

    @PostMapping("/{returnId}/cancel")
    @Operation(summary = "Withdraw a return", description = "The customer can withdraw it until it is decided.")
    public Mono<ReturnResponse> cancel(@PathVariable String returnId) {
        String id = QueryParams.uuid(returnId, RETURN_ID);
        return currentUserResolver.currentUser().flatMap(user -> returnService.cancel(user, id));
    }

    @PostMapping("/{returnId}/accept")
    @Operation(summary = "Accept a return",
            description = "Refunds the customer and puts the stock back unless restock is false. For the shop that "
                    + "sold the item or orders:manage. Repeating the call finishes an interrupted return.")
    public Mono<ReturnResponse> accept(@PathVariable String returnId,
                                       @Valid @RequestBody(required = false) AcceptReturnRequest request) {
        String id = QueryParams.uuid(returnId, RETURN_ID);
        AcceptReturnRequest decision = request == null ? new AcceptReturnRequest(null, null) : request;
        return currentUserResolver.currentUser().flatMap(user -> returnService.accept(user, id, decision));
    }

    @PostMapping("/{returnId}/reject")
    @Operation(summary = "Reject a return",
            description = "Needs a note for the customer. For the shop that sold the item or orders:manage.")
    public Mono<ReturnResponse> reject(@PathVariable String returnId,
                                       @Valid @RequestBody RejectReturnRequest request) {
        String id = QueryParams.uuid(returnId, RETURN_ID);
        return currentUserResolver.currentUser().flatMap(user -> returnService.reject(user, id, request.note()));
    }
}
