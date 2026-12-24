package com.shopmcp.vendor.service;

import com.shopmcp.vendor.client.ProductClient;
import com.shopmcp.vendor.client.UserClient;
import com.shopmcp.vendor.dto.request.InternalVendorSearchRequest;
import com.shopmcp.vendor.dto.response.PageResponse;
import com.shopmcp.vendor.dto.response.VendorCountsResponse;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.InvalidVendorStateException;
import com.shopmcp.vendor.exception.OwnStoreApprovalException;
import com.shopmcp.vendor.exception.ValidationException;
import com.shopmcp.vendor.exception.VendorNotFoundException;
import com.shopmcp.vendor.exception.VendorVersionConflictException;
import com.shopmcp.vendor.mapper.VendorMapper;
import com.shopmcp.vendor.repository.VendorRepository;
import com.shopmcp.vendor.repository.VendorSearch;
import com.shopmcp.vendor.repository.VendorSortField;
import com.shopmcp.vendor.repository.VendorStatusHistoryRepository;
import com.shopmcp.vendor.security.CurrentUser;
import com.shopmcp.vendor.util.SearchTokens;
import com.shopmcp.vendor.web.PageQuery;
import com.shopmcp.vendor.web.SortQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class VendorModerationService {

    public static final String SORT_CREATED_AT = "createdAt";
    public static final String SORT_STORE_NAME = "storeName";
    private static final String SORT = "sort";
    private static final String CREATED_SORT_REQUIRED = "must sort by createdAt when a date range is set";
    private static final SortQuery NEWEST_FIRST = new SortQuery(SORT_CREATED_AT, true);
    public static final SortQuery DEFAULT_SORT = new SortQuery(SORT_CREATED_AT, true);

    private static final Logger log = LoggerFactory.getLogger(VendorModerationService.class);
    private static final Map<String, VendorSortField> SORT_FIELDS = Map.of(
            SORT_CREATED_AT, VendorSortField.CREATED_AT,
            SORT_STORE_NAME, VendorSortField.STORE_NAME);

    private final VendorRepository vendorRepository;
    private final VendorStatusHistoryRepository historyRepository;
    private final UserClient userClient;
    private final ProductClient productClient;
    private final VendorNotifier vendorNotifier;
    private final Clock clock;

    public VendorModerationService(VendorRepository vendorRepository, VendorStatusHistoryRepository historyRepository,
                              UserClient userClient, ProductClient productClient, VendorNotifier vendorNotifier,
                              Clock clock) {
        this.vendorRepository = vendorRepository;
        this.historyRepository = historyRepository;
        this.userClient = userClient;
        this.productClient = productClient;
        this.vendorNotifier = vendorNotifier;
        this.clock = clock;
    }

    public static Set<String> sortableFields() {
        return SORT_FIELDS.keySet();
    }

    public Mono<PageResponse<VendorDetailResponse>> list(VendorStatus status, String search, PageQuery pageQuery,
                                                        SortQuery sort) {
        return find(new VendorSearch(Optional.ofNullable(status), SearchTokens.queryToken(search),
                SORT_FIELDS.get(sort.field()), sort.descending()), pageQuery);
    }

    public Mono<PageResponse<VendorDetailResponse>> search(InternalVendorSearchRequest request) {
        return Mono.defer(() -> {
            SortQuery sort = SortQuery.parse(request.sort(), SORT_FIELDS.keySet(), NEWEST_FIRST);
            if (request.hasDateRange() && !SORT_CREATED_AT.equals(sort.field())) {
                throw new ValidationException(SORT, CREATED_SORT_REQUIRED, request.sort());
            }
            return find(new VendorSearch(Optional.ofNullable(request.status()),
                            SearchTokens.queryToken(request.search()), SORT_FIELDS.get(sort.field()),
                            sort.descending(), request.createdFrom(), request.createdTo()),
                    PageQuery.of(request.page(), request.size()));
        });
    }

    public Mono<VendorCountsResponse> counts(Instant createdFrom, Instant createdTo) {
        return Mono.zip(countByStatus(VendorStatus.PENDING), countByStatus(VendorStatus.APPROVED),
                        countByStatus(VendorStatus.REJECTED), countByStatus(VendorStatus.SUSPENDED),
                        vendorRepository.count(new VendorSearch(Optional.empty(), Optional.empty(),
                                VendorSortField.CREATED_AT, true, createdFrom, createdTo)))
                .map(counts -> new VendorCountsResponse(
                        counts.getT1() + counts.getT2() + counts.getT3() + counts.getT4(), counts.getT1(),
                        counts.getT2(), counts.getT3(), counts.getT4(), counts.getT5()));
    }

    private Mono<Long> countByStatus(VendorStatus status) {
        return vendorRepository.count(new VendorSearch(Optional.of(status), Optional.empty(),
                VendorSortField.CREATED_AT, true));
    }

    private Mono<PageResponse<VendorDetailResponse>> find(VendorSearch criteria, PageQuery pageQuery) {
        return Mono.zip(vendorRepository.search(criteria, pageQuery)
                                .map(vendor -> VendorMapper.toDetail(vendor, List.of()))
                                .collectList(),
                        vendorRepository.count(criteria))
                .map(page -> PageResponse.of(page.getT1(), pageQuery, page.getT2()));
    }

    public Mono<VendorDetailResponse> get(String vendorId) {
        return Mono.zip(findVendor(vendorId), historyRepository.findByVendorIdOrderByCreatedAtAsc(vendorId)
                        .collectList())
                .map(result -> VendorMapper.toDetail(result.getT1(), result.getT2()));
    }

    public Mono<VendorDetailResponse> approve(String vendorId, CurrentUser admin) {
        return loadForApproval(vendorId, VendorStatus.PENDING, admin)
                .flatMap(vendor -> userClient.grantVendorRole(vendor.userId())
                        .doOnError(error -> logDownstreamFailure("approve", vendor, error))
                        .then(Mono.defer(() -> commitTransition(vendor, vendor.approve(admin.userId(), now()),
                                null, admin))))
                .flatMap(vendor -> vendorNotifier.approved(vendor).thenReturn(vendor))
                .doOnNext(vendor -> logTransition("Vendor approved", vendor, admin))
                .flatMap(this::withHistory);
    }

    public Mono<VendorDetailResponse> reject(String vendorId, String reason, CurrentUser admin) {
        return loadForTransition(vendorId, VendorStatus.PENDING, VendorStatus.REJECTED)
                .flatMap(vendor -> commitTransition(vendor, vendor.reject(reason, now()), reason, admin))
                .flatMap(vendor -> vendorNotifier.rejected(vendor).thenReturn(vendor))
                .doOnNext(vendor -> logTransition("Vendor rejected", vendor, admin))
                .flatMap(this::withHistory);
    }

    public Mono<VendorDetailResponse> suspend(String vendorId, String reason, CurrentUser admin) {
        return loadForTransition(vendorId, VendorStatus.APPROVED, VendorStatus.SUSPENDED)
                .flatMap(vendor -> productClient.setVendorVisibility(vendor.id(), false)
                        .doOnError(error -> logDownstreamFailure("suspend", vendor, error))
                        .then(Mono.defer(() -> commitTransition(vendor, vendor.suspend(reason, now()), reason,
                                admin))))
                .flatMap(vendor -> vendorNotifier.suspended(vendor).thenReturn(vendor))
                .doOnNext(vendor -> logTransition("Vendor suspended", vendor, admin))
                .flatMap(this::withHistory);
    }

    public Mono<VendorDetailResponse> reactivate(String vendorId, CurrentUser admin) {
        return loadForApproval(vendorId, VendorStatus.SUSPENDED, admin)
                .flatMap(vendor -> productClient.setVendorVisibility(vendor.id(), true)
                        .doOnError(error -> logDownstreamFailure("reactivate", vendor, error))
                        .then(Mono.defer(() -> commitTransition(vendor, vendor.reactivate(now()), null, admin))))
                .flatMap(vendor -> vendorNotifier.reactivated(vendor).thenReturn(vendor))
                .doOnNext(vendor -> logTransition("Vendor reactivated", vendor, admin))
                .flatMap(this::withHistory);
    }

    private Mono<Vendor> findVendor(String vendorId) {
        return vendorRepository.findById(vendorId)
                .switchIfEmpty(Mono.error(VendorNotFoundException::byId));
    }

    private Mono<Vendor> loadForApproval(String vendorId, VendorStatus required, CurrentUser admin) {
        return loadForTransition(vendorId, required, VendorStatus.APPROVED)
                .flatMap(vendor -> vendor.userId().equals(admin.userId())
                        ? Mono.error(new OwnStoreApprovalException())
                        : Mono.just(vendor));
    }

    private Mono<Vendor> loadForTransition(String vendorId, VendorStatus required, VendorStatus target) {
        return findVendor(vendorId)
                .flatMap(vendor -> vendor.status() == required && vendor.status().canTransitionTo(target)
                        ? Mono.just(vendor)
                        : Mono.error(InvalidVendorStateException.transition(vendor.status(), target)));
    }

    private Mono<Vendor> commitTransition(Vendor current, Vendor target, String reason, CurrentUser admin) {
        VendorStatusHistory history = VendorStatusHistory.of(current.id(), current.status(), target.status(), reason,
                admin.userId(), target.updatedAt());
        return vendorRepository.update(target, history)
                .onErrorMap(VendorVersionConflictException.class, conflict -> {
                    log.atWarn().setMessage("Vendor optimistic lock conflict")
                            .addKeyValue("vendorId", current.id())
                            .addKeyValue("adminId", admin.userId())
                            .log();
                    return InvalidVendorStateException.concurrentModification(conflict);
                });
    }

    private Mono<VendorDetailResponse> withHistory(Vendor vendor) {
        return historyRepository.findByVendorIdOrderByCreatedAtAsc(vendor.id())
                .collectList()
                .map(history -> VendorMapper.toDetail(vendor, history));
    }

    private void logTransition(String message, Vendor vendor, CurrentUser admin) {
        log.atInfo().setMessage(message)
                .addKeyValue("vendorId", vendor.id())
                .addKeyValue("userId", vendor.userId())
                .addKeyValue("adminId", admin.userId())
                .log();
    }

    private void logDownstreamFailure(String action, Vendor vendor, Throwable error) {
        log.atWarn().setMessage("Downstream call failed during vendor status change")
                .addKeyValue("action", action)
                .addKeyValue("vendorId", vendor.id())
                .addKeyValue("error", error.getMessage())
                .log();
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
