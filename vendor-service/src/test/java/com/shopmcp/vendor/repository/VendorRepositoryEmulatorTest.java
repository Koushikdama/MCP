package com.shopmcp.vendor.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.vendor.config.FirebaseProperties;
import com.shopmcp.vendor.entity.StoreRating;
import com.shopmcp.vendor.entity.Vendor;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.exception.DuplicateVendorKeyException;
import com.shopmcp.vendor.exception.UniqueVendorKey;
import com.shopmcp.vendor.exception.VendorVersionConflictException;
import com.shopmcp.vendor.repository.support.FirestoreFactory;
import com.shopmcp.vendor.repository.support.FirestoreReactive;
import com.shopmcp.vendor.support.VendorFixtures;
import com.shopmcp.vendor.util.Ids;
import com.shopmcp.vendor.web.PageQuery;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class VendorRepositoryEmulatorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String PROJECT_PREFIX = "demo-vendor-repo-";
    private static final int PROJECT_SUFFIX_LENGTH = 8;
    private static final int CONCURRENT_ATTEMPTS = 4;

    private Firestore firestore;
    private VendorRepository vendorRepository;
    private VendorStatusHistoryRepository historyRepository;

    @BeforeEach
    void connect() {
        String projectId = PROJECT_PREFIX + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH).toLowerCase(Locale.ROOT);
        firestore = FirestoreFactory.create(new FirebaseProperties(projectId, null,
                System.getenv("FIRESTORE_EMULATOR_HOST"), null));
        vendorRepository = new VendorRepository(firestore);
        historyRepository = new VendorStatusHistoryRepository(firestore);
    }

    @AfterEach
    void close() throws Exception {
        firestore.close();
    }

    @Test
    void insertedVendorIsFoundByIdAndUserWithHistory() {
        Vendor vendor = pending("Kaveri Handlooms", "kaveri-handlooms");

        StepVerifier.create(insert(vendor)).expectNext(vendor).expectComplete().verify(TIMEOUT);

        StepVerifier.create(vendorRepository.findById(vendor.id()))
                .expectNext(vendor)
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(vendorRepository.findByUserId(vendor.userId()))
                .expectNext(vendor)
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(historyRepository.findByVendorIdOrderByCreatedAtAsc(vendor.id()))
                .assertNext(history -> {
                    assertThat(history.fromStatus()).isNull();
                    assertThat(history.toStatus()).isEqualTo(VendorStatus.PENDING);
                })
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void unknownVendorIsEmpty() {
        StepVerifier.create(vendorRepository.findById(Ids.newId())).expectComplete().verify(TIMEOUT);
        StepVerifier.create(vendorRepository.findByUserId(Ids.newId())).expectComplete().verify(TIMEOUT);
    }

    @Test
    void secondVendorForSameUserIsRejected() {
        Vendor first = pending("Kaveri Handlooms", "kaveri-handlooms");
        Vendor second = Vendor.newApplication(Ids.newId(), first.userId(),
                VendorFixtures.profile("Other Store", "other-store"), VendorFixtures.GSTIN, VendorFixtures.NOW);
        StepVerifier.create(insert(first)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(insert(second))
                .expectErrorSatisfies(error -> assertDuplicate(error, UniqueVendorKey.USER))
                .verify(TIMEOUT);
        StepVerifier.create(vendorRepository.findById(second.id())).expectComplete().verify(TIMEOUT);
    }

    @Test
    void storeNameIsUniqueIgnoringCaseAndAccents() {
        StepVerifier.create(insert(pending("Café Mysore", "cafe-mysore")))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(insert(pending("CAFE MYSORE", "cafe-mysore-2")))
                .expectErrorSatisfies(error -> assertDuplicate(error, UniqueVendorKey.STORE_NAME))
                .verify(TIMEOUT);
    }

    @Test
    void slugIsUnique() {
        StepVerifier.create(insert(pending("Acme Audio", "acme-audio")))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(insert(pending("Acme-Audio", "acme-audio")))
                .expectErrorSatisfies(error -> assertDuplicate(error, UniqueVendorKey.SLUG))
                .verify(TIMEOUT);
    }

    @Test
    void concurrentApplicationsForSameNameProduceOneVendor() {
        List<Vendor> contenders = IntStream.range(0, CONCURRENT_ATTEMPTS)
                .mapToObj(attempt -> pending("Race Store", "race-store"))
                .toList();

        StepVerifier.create(Flux.fromIterable(contenders)
                        .flatMap(vendor -> insert(vendor).map(saved -> true)
                                .onErrorResume(DuplicateVendorKeyException.class, error -> Mono.just(false)))
                        .collectList())
                .assertNext(results -> assertThat(results).containsOnlyOnce(true))
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void renameReleasesOldGuardsAndBumpsVersion() {
        Vendor vendor = pending("Old Name", "old-name");
        StepVerifier.create(insert(vendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);
        Vendor renamed = vendor.withProfile(VendorFixtures.profile("New Name", "new-name"), Instant.now());

        StepVerifier.create(vendorRepository.update(renamed))
                .assertNext(saved -> assertThat(saved.version()).isEqualTo(1L))
                .expectComplete()
                .verify(TIMEOUT);

        StepVerifier.create(insert(pending("old name", "old-name")))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);
        StepVerifier.create(insert(pending("NEW name", "new-name-2")))
                .expectErrorSatisfies(error -> assertDuplicate(error, UniqueVendorKey.STORE_NAME))
                .verify(TIMEOUT);
    }

    @Test
    void renameToAnotherVendorsNameIsRejected() {
        Vendor acme = pending("Acme Audio", "acme-audio");
        Vendor kaveri = pending("Kaveri Handlooms", "kaveri-handlooms");
        StepVerifier.create(insert(acme).then(insert(kaveri))).expectNextCount(1).expectComplete().verify(TIMEOUT);

        Vendor clash = kaveri.withProfile(VendorFixtures.profile("ACME Audio", "acme-audio"), Instant.now());

        StepVerifier.create(vendorRepository.update(clash))
                .expectErrorSatisfies(error -> assertDuplicate(error, UniqueVendorKey.STORE_NAME))
                .verify(TIMEOUT);
        StepVerifier.create(vendorRepository.findById(kaveri.id()).map(saved -> saved.profile().storeName()))
                .expectNext("Kaveri Handlooms")
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void caseOnlyRenameKeepsOwnGuard() {
        Vendor vendor = pending("Acme Audio", "acme-audio");
        StepVerifier.create(insert(vendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(vendorRepository.update(
                        vendor.withProfile(VendorFixtures.profile("ACME AUDIO", "acme-audio"), Instant.now())))
                .assertNext(saved -> assertThat(saved.profile().storeName()).isEqualTo("ACME AUDIO"))
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(insert(pending("acme audio", "acme-audio-2")))
                .expectErrorSatisfies(error -> assertDuplicate(error, UniqueVendorKey.STORE_NAME))
                .verify(TIMEOUT);
    }

    @Test
    void staleVersionIsRejected() {
        Vendor vendor = pending("Kaveri Handlooms", "kaveri-handlooms");
        StepVerifier.create(insert(vendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);
        Vendor approved = vendor.approve("admin-1", Instant.now());
        VendorStatusHistory history = VendorStatusHistory.of(vendor.id(), VendorStatus.PENDING,
                VendorStatus.APPROVED, null, "admin-1", Instant.now());
        StepVerifier.create(vendorRepository.update(approved, history))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(vendorRepository.update(vendor.reject("Too late", Instant.now()),
                        VendorStatusHistory.of(vendor.id(), VendorStatus.PENDING, VendorStatus.REJECTED,
                                "Too late", "admin-2", Instant.now())))
                .expectError(VendorVersionConflictException.class)
                .verify(TIMEOUT);
        StepVerifier.create(historyRepository.findByVendorIdOrderByCreatedAtAsc(vendor.id())
                        .map(VendorStatusHistory::toStatus))
                .expectNext(VendorStatus.PENDING, VendorStatus.APPROVED)
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void searchFiltersByStatusAndTokenWithPaging() {
        Vendor acme = pending("Acme Audio", "acme-audio");
        Vendor audioHub = pending("Audio Hub", "audio-hub");
        Vendor kaveri = pending("Kaveri Handlooms", "kaveri-handlooms");
        StepVerifier.create(insert(acme).then(insert(audioHub)).then(insert(kaveri)))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);
        StepVerifier.create(vendorRepository.update(acme.approve("admin-1", Instant.now()))
                        .then(vendorRepository.update(audioHub.approve("admin-1", Instant.now()))))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);

        VendorSearch approvedAudio = VendorSearch.approvedByStoreName(Optional.of("aud"));
        StepVerifier.create(vendorRepository.search(approvedAudio, PageQuery.of(0, 10))
                        .map(vendor -> vendor.profile().storeName()))
                .expectNext("Acme Audio", "Audio Hub")
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(vendorRepository.search(approvedAudio, PageQuery.of(1, 1))
                        .map(vendor -> vendor.profile().storeName()))
                .expectNext("Audio Hub")
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(vendorRepository.count(approvedAudio)).expectNext(2L).expectComplete().verify(TIMEOUT);

        VendorSearch allNewestFirst = new VendorSearch(Optional.empty(), Optional.empty(),
                VendorSortField.CREATED_AT, true);
        StepVerifier.create(vendorRepository.count(allNewestFirst)).expectNext(3L).expectComplete().verify(TIMEOUT);
        VendorSearch future = new VendorSearch(Optional.empty(), Optional.empty(), VendorSortField.CREATED_AT, true,
                Instant.now().plusSeconds(3600), null);
        StepVerifier.create(vendorRepository.count(future)).expectNext(0L).expectComplete().verify(TIMEOUT);
        VendorSearch past = new VendorSearch(Optional.of(VendorStatus.APPROVED), Optional.empty(),
                VendorSortField.CREATED_AT, true, null, Instant.now().plusSeconds(3600));
        StepVerifier.create(vendorRepository.search(past, PageQuery.of(0, 10)).count())
                .expectNext(2L).expectComplete().verify(TIMEOUT);
        VendorSearch pendingOnly = new VendorSearch(Optional.of(VendorStatus.PENDING), Optional.empty(),
                VendorSortField.STORE_NAME, false);
        StepVerifier.create(vendorRepository.search(pendingOnly, PageQuery.of(0, 10)).map(Vendor::id))
                .expectNext(kaveri.id())
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void findAllByIdOmitsUnknownIds() {
        Vendor vendor = pending("Kaveri Handlooms", "kaveri-handlooms");
        StepVerifier.create(insert(vendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(vendorRepository.findAllById(List.of(vendor.id(), Ids.newId())).map(Vendor::id))
                .expectNext(vendor.id())
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(vendorRepository.findAllById(List.of())).expectComplete().verify(TIMEOUT);
    }

    @Test
    void guardDocumentsAreWrittenWithVendor() {
        Vendor vendor = pending("Kaveri Handlooms", "kaveri-handlooms");
        StepVerifier.create(insert(vendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection("uniq_store_names")
                                .document("kaveri handlooms").get())
                        .map(snapshot -> snapshot.getString("vendorId")))
                .expectNext(vendor.id())
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection("uniq_vendor_slugs")
                                .document("kaveri-handlooms").get())
                        .map(snapshot -> snapshot.getString("vendorId")))
                .expectNext(vendor.id())
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(FirestoreReactive.existing(() -> firestore.collection("uniq_vendor_users")
                                .document(vendor.userId()).get())
                        .map(snapshot -> snapshot.getString("vendorId")))
                .expectNext(vendor.id())
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void ratingSurvivesAProfileEditThatLoadedTheVendorEarlier() {
        Vendor vendor = pending("Kaveri Handlooms", "kaveri-handlooms");
        StoreRating rating = new StoreRating(new BigDecimal("4.3"), 7);
        StepVerifier.create(insert(vendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(vendorRepository.updateRating(vendor.id(), rating))
                .expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(vendorRepository.update(vendor.approve("admin-1", Instant.now())))
                .assertNext(saved -> assertThat(saved.rating()).isEqualTo(rating))
                .expectComplete()
                .verify(TIMEOUT);

        StepVerifier.create(vendorRepository.findById(vendor.id()))
                .assertNext(stored -> {
                    assertThat(stored.rating()).isEqualTo(rating);
                    assertThat(stored.version()).isEqualTo(1L);
                    assertThat(stored.isApproved()).isTrue();
                })
                .expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void ratingOfUnknownVendorIsNotStored() {
        StepVerifier.create(vendorRepository.updateRating(Ids.newId(), new StoreRating(BigDecimal.ONE, 1)))
                .expectNext(false).expectComplete().verify(TIMEOUT);
    }

    private Mono<Vendor> insert(Vendor vendor) {
        return vendorRepository.insert(vendor, List.of(VendorStatusHistory.of(vendor.id(), null,
                VendorStatus.PENDING, null, vendor.userId(), vendor.createdAt())));
    }

    private static Vendor pending(String storeName, String slug) {
        return Vendor.newApplication(Ids.newId(), Ids.newId(), VendorFixtures.profile(storeName, slug),
                VendorFixtures.GSTIN, Instant.now().truncatedTo(ChronoUnit.MILLIS));
    }

    private static void assertDuplicate(Throwable error, UniqueVendorKey key) {
        assertThat(error).isInstanceOf(DuplicateVendorKeyException.class);
        assertThat(((DuplicateVendorKeyException) error).key()).isEqualTo(key);
    }
}
