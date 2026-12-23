package com.shopmcp.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.entity.Role;
import com.shopmcp.user.support.EmulatorFirestore;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.EMULATOR_HOST_VARIABLE, matches = ".+")
class RoleRepositoryEmulatorTest {

    private static final Instant NOW = Instant.parse("2026-10-14T11:30:00Z");
    private static final String ROLE_NAME = "ORDER_MANAGER";
    private static final Role ROLE = Role.newCustom("role-1", ROLE_NAME, "Handles order escalations",
            List.of("orders:read", "orders:manage"), "admin-1", NOW);

    private Firestore firestore;
    private RoleRepository repository;
    private TransactionRunner transactionRunner;

    @BeforeEach
    void setUp() {
        firestore = EmulatorFirestore.connect();
        repository = new RoleRepository(firestore);
        transactionRunner = new TransactionRunner(firestore);
    }

    @AfterEach
    void tearDown() throws Exception {
        firestore.close();
    }

    @Test
    void createsRoleWithUniqueNameAndCounter() {
        StepVerifier.create(transactionRunner.run(tx -> repository.customRoleCount(tx)
                        .doOnNext(count -> {
                            repository.create(tx, ROLE);
                            repository.setCustomRoleCount(tx, count + 1);
                        })))
                .expectNext(0L)
                .verifyComplete();
        StepVerifier.create(transactionRunner.run(tx -> Mono.zip(repository.existsByName(tx, ROLE_NAME),
                        repository.customRoleCount(tx), repository.findByName(tx, ROLE_NAME))))
                .assertNext(result -> {
                    assertThat(result.getT1()).isTrue();
                    assertThat(result.getT2()).isEqualTo(1L);
                    assertThat(result.getT3()).isEqualTo(ROLE);
                })
                .verifyComplete();
        StepVerifier.create(repository.findById("role-1")).expectNext(ROLE).verifyComplete();
    }

    @Test
    void searchesAndDeletes() {
        StepVerifier.create(transactionRunner.run(tx -> {
                    repository.create(tx, ROLE);
                    return Mono.just(true);
                }))
                .expectNext(true)
                .verifyComplete();
        RoleQuery query = new RoleQuery(null, "escal", "name", false, 0, 20);
        StepVerifier.create(repository.search(query).map(Role::name)).expectNext(ROLE_NAME).verifyComplete();
        StepVerifier.create(repository.count(query)).expectNext(1L).verifyComplete();
        StepVerifier.create(transactionRunner.run(tx -> repository.findById(tx, "role-1")
                        .doOnNext(role -> repository.delete(tx, role))))
                .expectNextCount(1)
                .verifyComplete();
        StepVerifier.create(repository.findById("role-1")).verifyComplete();
        StepVerifier.create(transactionRunner.run(tx -> repository.existsByName(tx, ROLE_NAME)))
                .expectNext(false)
                .verifyComplete();
    }
}
