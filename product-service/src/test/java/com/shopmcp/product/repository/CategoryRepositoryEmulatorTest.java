package com.shopmcp.product.repository;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.ELECTRONICS;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.WEARABLES;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.support.EmulatorSupport;
import com.shopmcp.product.support.TestData;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorSupport.EMULATOR_HOST_VARIABLE, matches = ".+")
class CategoryRepositoryEmulatorTest {

    private static final String PROJECT_ID = "demo-product-categories";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static Firestore firestore;

    private final CategoryRepository repository = new CategoryRepository(firestore);

    @BeforeAll
    static void connect() {
        firestore = EmulatorSupport.connect(PROJECT_ID);
    }

    @AfterAll
    static void close() throws Exception {
        firestore.close();
    }

    @BeforeEach
    void clear() throws Exception {
        EmulatorSupport.clear(PROJECT_ID);
    }

    @Test
    void slugIsGloballyUnique() {
        Category electronics = TestData.topLevel(ELECTRONICS, "Electronics", "electronics");
        Category duplicate = TestData.topLevel(WEARABLES, "Electronics Two", "electronics");

        StepVerifier.create(repository.create(electronics)).expectNextCount(1).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.create(duplicate))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOfSatisfying(
                        UniqueConstraintViolationException.class,
                        violation -> assertThat(violation.violates(CategoryRepository.SLUG_CONSTRAINT)).isTrue()))
                .verify(TIMEOUT);
        StepVerifier.create(repository.findSlugOwner("electronics")).expectNext(ELECTRONICS).expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(repository.findById(WEARABLES)).expectComplete().verify(TIMEOUT);
    }

    @Test
    void slugChangeMovesTheGuard() {
        Category audio = TestData.child(AUDIO, ELECTRONICS, "Audio", "audio");
        Category renamed = new Category(AUDIO, ELECTRONICS, "Sound", "sound", null, 2, true, NOW,
                NOW.plusSeconds(60));

        StepVerifier.create(repository.create(audio).then(repository.update(renamed, "audio")))
                .assertNext(updated -> assertThat(updated.slug()).isEqualTo("sound"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findSlugOwner("audio")).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findSlugOwner("sound")).expectNext(AUDIO).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.create(TestData.child(WEARABLES, ELECTRONICS, "Audio", "audio")))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.update(new Category(AUDIO, ELECTRONICS, "Sound", "audio", null, 2, true, NOW,
                        NOW.plusSeconds(120)), "sound"))
                .expectError(UniqueConstraintViolationException.class)
                .verify(TIMEOUT);
        StepVerifier.create(repository.findById(AUDIO).map(Category::slug)).expectNext("sound").expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void findsChildrenAndDeletesWithGuard() {
        Category electronics = TestData.topLevel(ELECTRONICS, "Electronics", "electronics");
        Category audio = TestData.child(AUDIO, ELECTRONICS, "Audio", "audio");
        Category wearables = TestData.child(WEARABLES, ELECTRONICS, "Wearables", "wearables");
        StepVerifier.create(repository.create(electronics).then(repository.create(audio))
                        .then(repository.create(wearables)))
                .expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(repository.findByParentId(ELECTRONICS).map(Category::id).collectList())
                .assertNext(ids -> assertThat(ids).containsExactlyInAnyOrder(AUDIO, WEARABLES))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.existsByParentId(ELECTRONICS)).expectNext(true).expectComplete()
                .verify(TIMEOUT);
        StepVerifier.create(repository.findAllById(List.of(AUDIO, WEARABLES, "missing")).count())
                .expectNext(2L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.delete(audio).then(repository.findSlugOwner("audio")))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findAll().count()).expectNext(2L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.existsByParentId(AUDIO)).expectNext(false).expectComplete().verify(TIMEOUT);
    }
}
