package com.shopmcp.vendor.service;

import com.shopmcp.vendor.dto.request.ApplyVendorRequest;
import com.shopmcp.vendor.dto.request.UpdateRatingRequest;
import com.shopmcp.vendor.dto.request.UpdateVendorProfileRequest;
import com.shopmcp.vendor.dto.response.PageResponse;
import com.shopmcp.vendor.dto.response.VendorDetailResponse;
import com.shopmcp.vendor.dto.response.VendorResponse;
import com.shopmcp.vendor.dto.response.VendorSummaryResponse;
import com.shopmcp.vendor.entity.StoreProfile;
import com.shopmcp.vendor.entity.StoreRating;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.DuplicateVendorKeyException;
import com.shopmcp.vendor.exception.InvalidVendorStateException;
import com.shopmcp.vendor.exception.StoreNameTakenException;
import com.shopmcp.vendor.exception.VendorApplicationExistsException;
import com.shopmcp.vendor.exception.VendorNotActiveException;
import com.shopmcp.vendor.exception.VendorNotFoundException;
import com.shopmcp.vendor.exception.VendorVersionConflictException;
import com.shopmcp.vendor.mapper.VendorMapper;
import com.shopmcp.vendor.repository.VendorRepository;
import com.shopmcp.vendor.repository.VendorSearch;
import com.shopmcp.vendor.security.CurrentUser;
import com.shopmcp.vendor.util.Ids;
import com.shopmcp.vendor.util.SearchTokens;
import com.shopmcp.vendor.web.PageQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class VendorService {

    private static final Logger log = LoggerFactory.getLogger(VendorService.class);

    private final VendorRepository vendorRepository;
    private final SlugGenerator slugGenerator;
    private final VendorNotifier vendorNotifier;
    private final Clock clock;

    public VendorService(VendorRepository vendorRepository, SlugGenerator slugGenerator,
                         VendorNotifier vendorNotifier, Clock clock) {
        this.vendorRepository = vendorRepository;
        this.slugGenerator = slugGenerator;
        this.vendorNotifier = vendorNotifier;
        this.clock = clock;
    }

    public Mono<PageResponse<VendorDetailResponse>> listApproved(String search, PageQuery pageQuery) {
        VendorSearch criteria = VendorSearch.approvedByStoreName(SearchTokens.queryToken(search));
        return Mono.zip(vendorRepository.search(criteria, pageQuery).map(VendorMapper::toPublic).collectList(),
                        vendorRepository.count(criteria))
                .map(page -> PageResponse.of(page.getT1(), pageQuery, page.getT2()));
    }

    public Mono<VendorDetailResponse> getApproved(String vendorId) {
        return vendorRepository.findById(vendorId)
                .filter(Vendor::isApproved)
                .switchIfEmpty(Mono.error(VendorNotFoundException::byId))
                .map(VendorMapper::toPublic);
    }

    public Mono<VendorResponse> apply(CurrentUser user, ApplyVendorRequest request) {
        StoreProfile profile = VendorMapper.toProfile(request, slugGenerator.slugify(request.storeName()));
        return vendorRepository.findByUserId(user.userId())
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(existing -> existing
                        .map(vendor -> reapply(vendor, profile, request.gstin(), user))
                        .orElseGet(() -> createApplication(profile, request.gstin(), user)))
                .onErrorMap(error -> applicationConflict(error, profile.storeName()))
                .flatMap(vendor -> vendorNotifier.applicationReceived(vendor).thenReturn(vendor))
                .doOnNext(vendor -> log.atInfo().setMessage("Vendor applied")
                        .addKeyValue("vendorId", vendor.id())
                        .addKeyValue("userId", vendor.userId())
                        .log())
                .map(VendorMapper::toOwner);
    }

    public Mono<VendorResponse> getMine(CurrentUser user) {
        return findOwn(user).map(VendorMapper::toOwner);
    }

    public Mono<VendorResponse> updateMine(CurrentUser user, UpdateVendorProfileRequest request) {
        StoreProfile profile = VendorMapper.toProfile(request, slugGenerator.slugify(request.storeName()));
        return findOwn(user)
                .flatMap(vendor -> vendor.isApproved()
                        ? vendorRepository.update(vendor.withProfile(profile, now()))
                        : Mono.error(new VendorNotActiveException(vendor.status())))
                .onErrorMap(error -> profileConflict(error, profile.storeName()))
                .map(VendorMapper::toOwner);
    }

    public Mono<VendorSummaryResponse> findByUserId(String userId) {
        return vendorRepository.findByUserId(userId)
                .switchIfEmpty(Mono.error(VendorNotFoundException::forUser))
                .map(VendorMapper::toSummary);
    }

    public Flux<VendorSummaryResponse> findByIds(Collection<String> vendorIds) {
        List<String> distinctIds = vendorIds.stream().distinct().toList();
        return vendorRepository.findAllById(distinctIds).map(VendorMapper::toSummary);
    }

    public Mono<Void> updateRating(String vendorId, UpdateRatingRequest request) {
        return vendorRepository.updateRating(vendorId, new StoreRating(request.average(), request.count()))
                .filter(Boolean::booleanValue)
                .switchIfEmpty(Mono.error(VendorNotFoundException::byId))
                .then();
    }

    private Mono<Vendor> findOwn(CurrentUser user) {
        return vendorRepository.findByUserId(user.userId())
                .switchIfEmpty(Mono.error(VendorNotFoundException::forCurrentUser));
    }

    private Mono<Vendor> createApplication(StoreProfile profile, String gstin, CurrentUser user) {
        Instant now = now();
        Vendor vendor = Vendor.newApplication(Ids.newId(), user.userId(), profile, gstin, now);
        VendorStatusHistory history = VendorStatusHistory.of(vendor.id(), null, VendorStatus.PENDING, null,
                user.userId(), now);
        return vendorRepository.insert(vendor, List.of(history));
    }

    private Mono<Vendor> reapply(Vendor existing, StoreProfile profile, String gstin, CurrentUser user) {
        if (!existing.status().canTransitionTo(VendorStatus.PENDING)) {
            return Mono.error(VendorApplicationExistsException.withStatus(existing.status()));
        }
        Instant now = now();
        VendorStatusHistory history = VendorStatusHistory.of(existing.id(), existing.status(), VendorStatus.PENDING,
                null, user.userId(), now);
        return vendorRepository.update(existing.reapply(profile, gstin, now), history);
    }

    private static Throwable applicationConflict(Throwable error, String storeName) {
        return switch (error) {
            case DuplicateVendorKeyException duplicate when duplicate.isUserKey() ->
                    VendorApplicationExistsException.concurrent();
            case DuplicateVendorKeyException duplicate -> new StoreNameTakenException(storeName);
            case VendorVersionConflictException conflict -> VendorApplicationExistsException.concurrent();
            default -> error;
        };
    }

    private static Throwable profileConflict(Throwable error, String storeName) {
        return switch (error) {
            case DuplicateVendorKeyException duplicate -> new StoreNameTakenException(storeName);
            case VendorVersionConflictException conflict -> InvalidVendorStateException.concurrentModification(conflict);
            default -> error;
        };
    }

    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
