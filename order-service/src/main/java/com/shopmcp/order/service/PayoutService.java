package com.shopmcp.order.service;

import com.shopmcp.order.client.NotificationClient;
import com.shopmcp.order.client.VendorClient;
import com.shopmcp.order.client.dto.NotificationRequestDto;
import com.shopmcp.order.client.dto.VendorSummaryDto;
import com.shopmcp.order.config.OrderProperties;
import com.shopmcp.order.dto.request.CreatePayoutRequest;
import com.shopmcp.order.dto.response.BalanceResponse;
import com.shopmcp.order.dto.response.EarningResponse;
import com.shopmcp.order.dto.response.PageResponse;
import com.shopmcp.order.dto.response.PayoutResponse;
import com.shopmcp.order.entity.EarningStatus;
import com.shopmcp.order.entity.Payout;
import com.shopmcp.order.entity.VendorAccount;
import com.shopmcp.order.entity.VendorEarning;
import com.shopmcp.order.exception.NothingToPayException;
import com.shopmcp.order.exception.OwnStorePayoutException;
import com.shopmcp.order.exception.PayoutNotFoundException;
import com.shopmcp.order.exception.ValidationException;
import com.shopmcp.order.mapper.PayoutMapper;
import com.shopmcp.order.repository.PayoutRepository;
import com.shopmcp.order.security.CurrentUser;
import com.shopmcp.order.security.Permission;
import com.shopmcp.order.util.Ids;
import com.shopmcp.order.util.Money;
import com.shopmcp.order.web.PageQuery;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class PayoutService {

    private static final String REFERENCE_TYPE = "PAYOUT";
    private static final List<String> CHANNELS = List.of("IN_APP", "EMAIL");
    private static final Logger log = LoggerFactory.getLogger(PayoutService.class);

    private final PayoutRepository repository;
    private final StoreContextService storeContextService;
    private final VendorClient vendorClient;
    private final NotificationClient notificationClient;
    private final PayoutMapper mapper;
    private final OrderProperties.Payouts properties;
    private final Clock clock;

    public PayoutService(PayoutRepository repository, StoreContextService storeContextService,
                         VendorClient vendorClient, NotificationClient notificationClient, PayoutMapper mapper,
                         OrderProperties orderProperties, Clock clock) {
        this.repository = repository;
        this.storeContextService = storeContextService;
        this.vendorClient = vendorClient;
        this.notificationClient = notificationClient;
        this.mapper = mapper;
        this.properties = orderProperties.payouts();
        this.clock = clock;
    }

    public Mono<BalanceResponse> ownBalance(CurrentUser vendor) {
        return storeContextService.requireOwnStore(vendor.userId())
                .flatMap(store -> repository.findAccount(store.id())
                        .defaultIfEmpty(VendorAccount.empty(store.id()))
                        .flatMap(account -> balance(account, store.storeName())));
    }

    public Mono<PageResponse<BalanceResponse>> balances(PageQuery page) {
        return Mono.zip(repository.findAccounts(page).collectList(), repository.countAccounts())
                .flatMap(parts -> storeNames(parts.getT1())
                        .flatMapMany(names -> Flux.fromIterable(parts.getT1())
                                .flatMapSequential(account -> balance(account, names.get(account.vendorId()))))
                        .collectList()
                        .map(balances -> PageResponse.of(balances, page, parts.getT2())));
    }

    public Mono<PageResponse<EarningResponse>> earnings(CurrentUser caller, String vendorId, EarningStatus status,
                                                        PageQuery page) {
        return visibleVendor(caller, vendorId).flatMap(vendor -> Mono.zip(
                        repository.findEarnings(vendor.orElse(null), status, page).map(mapper::toResponse)
                                .collectList(),
                        repository.countEarnings(vendor.orElse(null), status))
                .map(parts -> PageResponse.of(parts.getT1(), page, parts.getT2())));
    }

    public Mono<PageResponse<PayoutResponse>> payouts(CurrentUser caller, String vendorId, PageQuery page) {
        Function<Payout, PayoutResponse> view = canReadAll(caller) ? mapper::toFullResponse : mapper::toResponse;
        return visibleVendor(caller, vendorId).flatMap(vendor -> Mono.zip(
                        repository.findPayouts(vendor.orElse(null), page).map(view).collectList(),
                        repository.countPayouts(vendor.orElse(null)))
                .map(parts -> PageResponse.of(parts.getT1(), page, parts.getT2())));
    }

    public Mono<PayoutResponse> get(CurrentUser caller, String payoutId) {
        Mono<Payout> payout = repository.findPayout(payoutId);
        if (canReadAll(caller)) {
            return payout.switchIfEmpty(Mono.error(() -> new PayoutNotFoundException(payoutId)))
                    .map(mapper::toFullResponse);
        }
        return storeContextService.requireOwnStoreId(caller.userId())
                .flatMap(storeId -> payout.filter(found -> found.vendorId().equals(storeId)))
                .switchIfEmpty(Mono.error(() -> new PayoutNotFoundException(payoutId)))
                .map(mapper::toResponse);
    }

    public Mono<PayoutResponse> pay(CurrentUser manager, CreatePayoutRequest request) {
        return storeContextService.findOwnStoreId(manager.userId())
                .filter(ownStore -> ownStore.filter(request.vendorId()::equals).isEmpty())
                .switchIfEmpty(Mono.error(OwnStorePayoutException::new))
                .flatMap(ownStore -> {
                    Instant now = clock.instant();
                    return repository.pay(request.vendorId(), now, properties.maxEarningsPerPayout(),
                            earnings -> toPayout(manager, request, earnings, now));
                })
                .doOnNext(this::notifyVendor)
                .map(mapper::toFullResponse);
    }

    private Mono<BalanceResponse> balance(VendorAccount account, String storeName) {
        return repository.availableAmount(account.vendorId(), clock.instant())
                .map(owed -> mapper.toBalance(account, storeName, owed, properties.commissionPercent()));
    }

    private Mono<Map<String, String>> storeNames(List<VendorAccount> accounts) {
        return vendorClient.findByIds(accounts.stream().map(VendorAccount::vendorId).toList())
                .map(vendors -> vendors.stream()
                        .collect(Collectors.toMap(VendorSummaryDto::id, VendorSummaryDto::storeName)))
                .onErrorResume(error -> {
                    log.atWarn().setMessage("Could not load store names for balances")
                            .addKeyValue("error", error.getMessage())
                            .log();
                    return Mono.just(Map.of());
                });
    }

    private Mono<Optional<String>> visibleVendor(CurrentUser caller, String vendorId) {
        if (canReadAll(caller)) {
            return Mono.just(Optional.ofNullable(vendorId));
        }
        if (vendorId != null) {
            return Mono.error(new ValidationException("vendorId", "filter requires the "
                    + Permission.PAYOUTS_READ.value() + " permission", vendorId));
        }
        return storeContextService.requireOwnStoreId(caller.userId()).map(Optional::of);
    }

    private void notifyVendor(Payout payout) {
        NotificationDispatch.send(notificationClient, new NotificationRequestDto("VENDOR", payout.vendorId(),
                "PAYOUT_PAID", "Payout sent", "A payout of " + payout.amount() + " " + payout.currency()
                        + " was recorded for your store (reference " + payout.reference() + ").", CHANNELS,
                REFERENCE_TYPE, payout.id()));
    }

    private static Payout toPayout(CurrentUser manager, CreatePayoutRequest request, List<VendorEarning> earnings,
                                   Instant now) {
        if (earnings.isEmpty()) {
            throw new NothingToPayException(request.vendorId());
        }
        return new Payout(Ids.newId(), request.vendorId(), sum(earnings, VendorEarning::net),
                sum(earnings, VendorEarning::gross), sum(earnings, VendorEarning::commission), Money.CURRENCY,
                earnings.size(), request.reference().trim(), request.note(), manager.userId(), now);
    }

    private static BigDecimal sum(List<VendorEarning> earnings, Function<VendorEarning, BigDecimal> amount) {
        return earnings.stream().map(amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static boolean canReadAll(CurrentUser caller) {
        return caller.hasPermission(Permission.PAYOUTS_READ);
    }
}
