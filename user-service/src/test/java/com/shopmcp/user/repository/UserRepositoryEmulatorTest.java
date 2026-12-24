package com.shopmcp.user.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.user.entity.User;
import com.shopmcp.user.entity.UserStatus;
import com.shopmcp.user.security.SystemRole;
import com.shopmcp.user.support.EmulatorFirestore;
import com.shopmcp.user.support.Users;
import com.shopmcp.user.util.SearchTokens;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorFirestore.EMULATOR_HOST_VARIABLE, matches = ".+")
class UserRepositoryEmulatorTest {

    private static final String CREATED_AT = "createdAt";
    private static final int PAGE_SIZE = 20;

    private Firestore firestore;
    private UserRepository repository;
    private TransactionRunner transactionRunner;

    @BeforeEach
    void setUp() {
        firestore = EmulatorFirestore.connect();
        repository = new UserRepository(firestore);
        transactionRunner = new TransactionRunner(firestore);
        User vendor = Users.user("user-vendor", UserStatus.ACTIVE,
                List.of(SystemRole.USER.name(), SystemRole.VENDOR.name()));
        User customer = Users.customer("user-customer");
        User admin = Users.admin("user-admin");
        User disabledAdmin = Users.user("user-disabled-admin", UserStatus.DISABLED,
                List.of(SystemRole.USER.name(), SystemRole.ADMIN.name()));
        StepVerifier.create(Flux.concat(repository.create(vendor), repository.create(customer),
                        repository.create(admin), repository.create(disabledAdmin)))
                .verifyComplete();
    }

    @AfterEach
    void tearDown() throws Exception {
        firestore.close();
    }

    @Test
    void roundTripsUser() {
        StepVerifier.create(repository.findById("user-vendor"))
                .assertNext(user -> {
                    assertThat(user.roles()).containsExactly(SystemRole.USER.name(), SystemRole.VENDOR.name());
                    assertThat(user.status()).isEqualTo(UserStatus.ACTIVE);
                    assertThat(user.createdAt()).isEqualTo(Users.CREATED);
                })
                .verifyComplete();
        StepVerifier.create(repository.findById("missing")).verifyComplete();
    }

    @Test
    void searchCombinesRoleAndText() {
        String token = SearchTokens.queryToken("user-ven").orElseThrow();
        UserQuery query = new UserQuery(UserStatus.ACTIVE, SystemRole.VENDOR.name(), token, CREATED_AT, true, 0,
                PAGE_SIZE);
        StepVerifier.create(repository.search(query).map(User::id))
                .expectNext("user-vendor")
                .verifyComplete();
        StepVerifier.create(repository.count(query)).expectNext(1L).verifyComplete();
        UserQuery byRole = new UserQuery(null, SystemRole.ADMIN.name(), null, CREATED_AT, false, 0, PAGE_SIZE);
        StepVerifier.create(repository.count(byRole)).expectNext(2L).verifyComplete();
    }

    @Test
    void countsActiveAdminsOnly() {
        StepVerifier.create(repository.findActiveAdmins().map(User::id))
                .expectNext("user-admin")
                .verifyComplete();
        StepVerifier.create(repository.existsActiveAdmin()).expectNext(true).verifyComplete();
        StepVerifier.create(transactionRunner.run(repository::countActiveAdmins)).expectNext(1).verifyComplete();
        StepVerifier.create(transactionRunner.run(tx -> repository.countByRole(tx, SystemRole.USER.name())))
                .expectNext(4L)
                .verifyComplete();
    }

    @Test
    void transactionalSaveUpdatesRoles() {
        StepVerifier.create(transactionRunner.run(tx -> repository.findById(tx, "user-customer")
                        .doOnNext(user -> repository.save(tx, user.withRoles(
                                List.of(SystemRole.USER.name(), SystemRole.VENDOR.name()))))))
                .expectNextCount(1)
                .verifyComplete();
        StepVerifier.create(repository.countByRole(SystemRole.VENDOR.name())).expectNext(2L).verifyComplete();
    }

    @Test
    void searchFiltersByCreationTime() {
        UserQuery inPeriod = new UserQuery(UserStatus.ACTIVE, SystemRole.VENDOR.name(), null, CREATED_AT, true, 0,
                PAGE_SIZE, Users.CREATED, Users.CREATED.plusSeconds(1));
        UserQuery later = new UserQuery(null, null, null, CREATED_AT, true, 0, PAGE_SIZE,
                Users.CREATED.plusSeconds(1), null);
        StepVerifier.create(repository.search(inPeriod).map(User::id)).expectNext("user-vendor").verifyComplete();
        StepVerifier.create(repository.count(inPeriod)).expectNext(1L).verifyComplete();
        StepVerifier.create(repository.count(later)).expectNext(0L).verifyComplete();
    }
}
