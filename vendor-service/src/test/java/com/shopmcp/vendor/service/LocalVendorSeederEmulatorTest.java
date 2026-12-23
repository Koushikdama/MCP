package com.shopmcp.vendor.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.vendor.config.FirebaseProperties;
import com.shopmcp.vendor.entity.VendorStatus;
import com.shopmcp.vendor.entity.VendorStatusHistory;
import com.shopmcp.vendor.repository.VendorRepository;
import com.shopmcp.vendor.repository.VendorStatusHistoryRepository;
import com.shopmcp.vendor.repository.support.FirestoreFactory;
import com.shopmcp.vendor.util.Ids;
import java.time.Duration;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class LocalVendorSeederEmulatorTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);
    private static final int MAX_POLLS = 100;
    private static final int PROJECT_SUFFIX_LENGTH = 8;
    private static final String ACME_ID = "5e8f2a7b-1c3d-4e9f-a0b1-c2d3e4f5a6b7";
    private static final String MASALA_ID = "2a3b4c5d-6e7f-4801-9a2b-3c4d5e6f7a8b";

    private Firestore firestore;
    private VendorRepository vendorRepository;
    private VendorStatusHistoryRepository historyRepository;

    @BeforeEach
    void connect() {
        String projectId = "demo-vendor-seed-"
                + Ids.newId().substring(0, PROJECT_SUFFIX_LENGTH).toLowerCase(Locale.ROOT);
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
    void seedsSampleVendorsOnceWithHistory() {
        LocalVendorSeeder seeder = new LocalVendorSeeder(vendorRepository);
        seeder.seed();

        StepVerifier.create(vendorRepository.findById(MASALA_ID)
                        .repeatWhenEmpty(MAX_POLLS, polls -> polls.delayElements(POLL_INTERVAL)))
                .assertNext(vendor -> {
                    assertThat(vendor.status()).isEqualTo(VendorStatus.REJECTED);
                    assertThat(vendor.rejectionReason()).startsWith("GSTIN does not match");
                })
                .expectComplete()
                .verify(TIMEOUT);
        seeder.seed();

        StepVerifier.create(vendorRepository.findById(ACME_ID))
                .assertNext(vendor -> {
                    assertThat(vendor.status()).isEqualTo(VendorStatus.APPROVED);
                    assertThat(vendor.profile().slug()).isEqualTo("acme-audio");
                })
                .expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(historyRepository.findByVendorIdOrderByCreatedAtAsc(ACME_ID).map(VendorStatusHistory::toStatus))
                .expectNext(VendorStatus.PENDING, VendorStatus.APPROVED)
                .expectComplete()
                .verify(TIMEOUT);
    }
}
