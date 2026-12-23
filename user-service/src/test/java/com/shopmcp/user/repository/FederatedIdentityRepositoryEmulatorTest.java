package com.shopmcp.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.entity.FederatedIdentity;
import com.shopmcp.user.support.EmulatorFirestore;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.EMULATOR_HOST_VARIABLE, matches = ".+")
class FederatedIdentityRepositoryEmulatorTest {

    private static final Instant LINKED = Instant.parse("2026-10-05T11:20:45Z");
    private static final String GOOGLE = "google.com";

    private Firestore firestore;
    private FederatedIdentityRepository repository;

    @BeforeEach
    void setUp() {
        firestore = EmulatorFirestore.connect();
        repository = new FederatedIdentityRepository(firestore);
    }

    @AfterEach
    void tearDown() throws Exception {
        firestore.close();
    }

    @Test
    void documentIdIsDeterministicAndSlashFree() {
        assertThat(FederatedIdentityRepository.documentId(GOOGLE, "1098")).isEqualTo("google.com:1098");
        assertThat(FederatedIdentityRepository.documentId(GOOGLE, "a/b")).isEqualTo("google.com:a%2Fb");
        assertThat(FederatedIdentityRepository.documentId(GOOGLE, "a%2Fb")).isNotEqualTo(
                FederatedIdentityRepository.documentId(GOOGLE, "a/b"));
    }

    @Test
    void linkRoundTripsAndKeepsFirstLinkOnConflict() {
        FederatedIdentity first = new FederatedIdentity("user-1", GOOGLE, "sub/1", "asha@example.com", LINKED);

        StepVerifier.create(repository.find(GOOGLE, "sub/1")).verifyComplete();
        StepVerifier.create(repository.link(first)).expectNext(first).verifyComplete();
        StepVerifier.create(repository.find(GOOGLE, "sub/1")).expectNext(first).verifyComplete();
        StepVerifier.create(repository.link(new FederatedIdentity("user-2", GOOGLE, "sub/1", "other@example.com",
                        LINKED)))
                .assertNext(link -> assertThat(link.userId()).isEqualTo("user-1"))
                .verifyComplete();
    }
}
