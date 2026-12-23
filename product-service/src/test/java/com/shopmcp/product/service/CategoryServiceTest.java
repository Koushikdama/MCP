package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.ELECTRONICS;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.WEARABLES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.dto.request.CreateCategoryRequest;
import com.shopmcp.product.dto.request.UpdateCategoryRequest;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.exception.CategoryAlreadyExistsException;
import com.shopmcp.product.exception.CategoryDepthExceededException;
import com.shopmcp.product.exception.CategoryNotEmptyException;
import com.shopmcp.product.exception.CategoryNotFoundException;
import com.shopmcp.product.exception.CategoryNotLeafException;
import com.shopmcp.product.exception.ShopException;
import com.shopmcp.product.repository.CategoryRepository;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.UniqueConstraintViolationException;
import com.shopmcp.product.support.TestData;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    private static final String NEW_ID = "0e4d6b8a-5c3f-4a1e-b2d9-8f7a6c5e4d31";

    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private TimeSource timeSource;

    private CategoryService categoryService;

    @BeforeEach
    void setUp() {
        categoryService = new CategoryService(categoryRepository, productRepository, new SlugGenerator(), timeSource);
    }

    @Test
    void createGeneratesSlugAndStoresTopLevelCategory() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findSlugOwner("smart-speakers")).thenReturn(Mono.empty());
        when(categoryRepository.create(any())).thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(categoryService.create(new CreateCategoryRequest("Smart Speakers", null, null, null,
                        null, null)))
                .assertNext(response -> {
                    assertThat(response.slug()).isEqualTo("smart-speakers");
                    assertThat(response.parentId()).isNull();
                    assertThat(response.active()).isTrue();
                    assertThat(response.children()).isEmpty();
                })
                .verifyComplete();
    }

    @Test
    void createUnderChildCategoryExceedsDepth() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findSlugOwner("earbuds")).thenReturn(Mono.empty());
        when(categoryRepository.findById(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS, "Audio",
                "audio")));

        StepVerifier.create(categoryService.create(new CreateCategoryRequest("Earbuds", null, null, AUDIO, 1, true)))
                .expectError(CategoryDepthExceededException.class)
                .verify();
        verify(categoryRepository, never()).create(any());
    }

    @Test
    void createUnderParentHoldingProductsIsRejected() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findSlugOwner("speakers")).thenReturn(Mono.empty());
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.just(TestData.topLevel(ELECTRONICS,
                "Electronics", "electronics")));
        when(productRepository.existsByCategoryId(ELECTRONICS)).thenReturn(Mono.just(true));

        StepVerifier.create(categoryService.create(new CreateCategoryRequest("Speakers", null, null, ELECTRONICS,
                        null, null)))
                .expectError(CategoryNotEmptyException.class)
                .verify();
    }

    @Test
    void createWithUnknownParentIsNotFound() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findSlugOwner("speakers")).thenReturn(Mono.empty());
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.empty());

        StepVerifier.create(categoryService.create(new CreateCategoryRequest("Speakers", null, null, ELECTRONICS,
                        null, null)))
                .expectError(CategoryNotFoundException.class)
                .verify();
    }

    @Test
    void createWithTakenSlugConflictsBeforeParentChecks() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findSlugOwner("audio")).thenReturn(Mono.just(AUDIO));

        StepVerifier.create(categoryService.create(new CreateCategoryRequest("Audio", "audio", null, ELECTRONICS,
                        null, null)))
                .expectError(CategoryAlreadyExistsException.class)
                .verify();
    }

    @Test
    void createSlugRaceMapsToAlreadyExists() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findSlugOwner("audio")).thenReturn(Mono.empty());
        when(categoryRepository.create(any())).thenReturn(Mono.error(new UniqueConstraintViolationException(
                CategoryRepository.SLUG_CONSTRAINT)));

        StepVerifier.create(categoryService.create(new CreateCategoryRequest("Audio", "audio", null, null, null,
                        null)))
                .expectError(CategoryAlreadyExistsException.class)
                .verify();
    }

    @Test
    void updateMovingCategoryWithChildrenUnderParentExceedsDepth() {
        Category fashion = TestData.topLevel(NEW_ID, "Fashion", "fashion");
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findById(NEW_ID)).thenReturn(Mono.just(fashion));
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.just(TestData.topLevel(ELECTRONICS,
                "Electronics", "electronics")));
        when(categoryRepository.findSlugOwner("fashion")).thenReturn(Mono.just(NEW_ID));
        when(categoryRepository.existsByParentId(NEW_ID)).thenReturn(Mono.just(true));

        StepVerifier.create(categoryService.update(NEW_ID, new UpdateCategoryRequest("Fashion", "fashion", null,
                        ELECTRONICS, 1, true)))
                .expectError(CategoryDepthExceededException.class)
                .verify();
    }

    @Test
    void updateSelfParentExceedsDepth() {
        when(timeSource.now()).thenReturn(NOW);
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.just(TestData.topLevel(ELECTRONICS,
                "Electronics", "electronics")));
        when(categoryRepository.findSlugOwner("electronics")).thenReturn(Mono.just(ELECTRONICS));

        StepVerifier.create(categoryService.update(ELECTRONICS, new UpdateCategoryRequest("Electronics",
                        "electronics", null, ELECTRONICS, 1, true)))
                .expectError(CategoryDepthExceededException.class)
                .verify();
    }

    @Test
    void deleteWithProductsIsNotEmpty() {
        when(categoryRepository.findById(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS, "Audio",
                "audio")));
        when(categoryRepository.existsByParentId(AUDIO)).thenReturn(Mono.just(false));
        when(productRepository.existsByCategoryId(AUDIO)).thenReturn(Mono.just(true));

        StepVerifier.create(categoryService.delete(AUDIO))
                .expectError(CategoryNotEmptyException.class)
                .verify();
        verify(categoryRepository, never()).delete(any());
    }

    @Test
    void deleteEmptyCategory() {
        Category audio = TestData.child(AUDIO, ELECTRONICS, "Audio", "audio");
        when(categoryRepository.findById(AUDIO)).thenReturn(Mono.just(audio));
        when(categoryRepository.existsByParentId(AUDIO)).thenReturn(Mono.just(false));
        when(productRepository.existsByCategoryId(AUDIO)).thenReturn(Mono.just(false));
        when(categoryRepository.delete(audio)).thenReturn(Mono.empty());

        StepVerifier.create(categoryService.delete(AUDIO)).verifyComplete();
    }

    @Test
    void requireActiveLeafRejectsParentCategory() {
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.just(TestData.topLevel(ELECTRONICS,
                "Electronics", "electronics")));
        when(categoryRepository.existsByParentId(ELECTRONICS)).thenReturn(Mono.just(true));

        StepVerifier.create(categoryService.requireActiveLeaf(ELECTRONICS))
                .expectErrorSatisfies(error -> {
                    assertThat(error).isInstanceOf(CategoryNotLeafException.class);
                    assertThat(((ShopException) error).getCode()).isEqualTo("VALIDATION_FAILED");
                })
                .verify();
    }

    @Test
    void requireActiveLeafRejectsInactiveCategory() {
        Category inactive = new Category(AUDIO, ELECTRONICS, "Audio", "audio", null, 1, false, NOW, NOW);
        when(categoryRepository.findById(AUDIO)).thenReturn(Mono.just(inactive));

        StepVerifier.create(categoryService.requireActiveLeaf(AUDIO))
                .expectError(CategoryNotFoundException.class)
                .verify();
    }

    @Test
    void treeHidesChildrenOfInactiveParents() {
        Category inactiveParent = new Category(ELECTRONICS, null, "Electronics", "electronics", null, 1, false, NOW,
                NOW);
        Category fashion = TestData.topLevel(NEW_ID, "Fashion", "fashion");
        when(categoryRepository.findAll()).thenReturn(Flux.just(inactiveParent, fashion,
                TestData.child(AUDIO, ELECTRONICS, "Audio", "audio"),
                TestData.child(WEARABLES, NEW_ID, "Shoes", "shoes")));

        StepVerifier.create(categoryService.findActiveTree().collectList())
                .assertNext(tree -> {
                    assertThat(tree).hasSize(1);
                    assertThat(tree.getFirst().slug()).isEqualTo("fashion");
                    assertThat(tree.getFirst().children()).extracting("slug").containsExactly("shoes");
                })
                .verifyComplete();
    }

    @Test
    void activeChildOfInactiveParentIsNotFound() {
        Category inactiveParent = new Category(ELECTRONICS, null, "Electronics", "electronics", null, 1, false, NOW,
                NOW);
        when(categoryRepository.findById(AUDIO)).thenReturn(Mono.just(TestData.child(AUDIO, ELECTRONICS, "Audio",
                "audio")));
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.just(inactiveParent));

        StepVerifier.create(categoryService.findActiveById(AUDIO))
                .expectError(CategoryNotFoundException.class)
                .verify();
    }

    @Test
    void subtreeOfParentIncludesChildren() {
        when(categoryRepository.findById(ELECTRONICS)).thenReturn(Mono.just(TestData.topLevel(ELECTRONICS,
                "Electronics", "electronics")));
        when(categoryRepository.findByParentId(ELECTRONICS)).thenReturn(Flux.just(
                TestData.child(AUDIO, ELECTRONICS, "Audio", "audio"),
                TestData.child(WEARABLES, ELECTRONICS, "Wearables", "wearables")));

        StepVerifier.create(categoryService.searchableCategoryIds(ELECTRONICS))
                .expectNext(List.of(ELECTRONICS, AUDIO, WEARABLES))
                .verifyComplete();
    }
}
