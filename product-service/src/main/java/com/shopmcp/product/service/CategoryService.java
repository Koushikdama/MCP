package com.shopmcp.product.service;

import com.shopmcp.product.dto.request.CreateCategoryRequest;
import com.shopmcp.product.dto.request.UpdateCategoryRequest;
import com.shopmcp.product.dto.response.CategoryRefResponse;
import com.shopmcp.product.dto.response.CategoryResponse;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.exception.CategoryAlreadyExistsException;
import com.shopmcp.product.exception.CategoryDepthExceededException;
import com.shopmcp.product.exception.CategoryNotEmptyException;
import com.shopmcp.product.exception.CategoryNotFoundException;
import com.shopmcp.product.exception.CategoryNotLeafException;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.mapper.CategoryMapper;
import com.shopmcp.product.repository.CategoryRepository;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.UniqueConstraintViolationException;
import com.shopmcp.product.util.Ids;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
public class CategoryService {

    private static final Logger log = LoggerFactory.getLogger(CategoryService.class);
    private static final int DEFAULT_DISPLAY_ORDER = 0;
    private static final String PARENT_NOT_TOP_LEVEL = "A parent category must be a top-level category.";
    private static final String SELF_PARENT = "A category cannot be its own parent.";
    private static final String CATEGORY_PARAMETER = "categoryId";
    private static final String TOO_MANY_CHILDREN = "has too many child categories to search in one query";
    private static final String HAS_CHILDREN = "A category with child categories cannot be moved under a parent.";

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final SlugGenerator slugGenerator;
    private final TimeSource timeSource;

    public CategoryService(CategoryRepository categoryRepository, ProductRepository productRepository,
                           SlugGenerator slugGenerator, TimeSource timeSource) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.slugGenerator = slugGenerator;
        this.timeSource = timeSource;
    }

    public Flux<CategoryResponse> findActiveTree() {
        return categoryRepository.findAll()
                .filter(Category::active)
                .collectList()
                .flatMapIterable(CategoryMapper::toTree);
    }

    public Mono<CategoryResponse> findActiveById(String categoryId) {
        return categoryRepository.findById(categoryId)
                .filter(Category::active)
                .flatMap(category -> activeBreadcrumb(category)
                        .flatMap(breadcrumb -> categoryRepository.findByParentId(category.id())
                                .filter(Category::active)
                                .collectList()
                                .map(children -> CategoryMapper.toResponse(category,
                                        CategoryMapper.toResponses(children), breadcrumb))))
                .switchIfEmpty(Mono.error(() -> new CategoryNotFoundException(categoryId)));
    }

    public Mono<CategoryResponse> create(CreateCategoryRequest request) {
        return Mono.defer(() -> {
            String slug = request.slug() == null ? slugGenerator.categorySlug(request.name()) : request.slug();
            Instant now = timeSource.now();
            Category category = new Category(Ids.newId(), request.parentId(), request.name().trim(), slug,
                    Texts.trimToNull(request.description()),
                    Objects.requireNonNullElse(request.displayOrder(), DEFAULT_DISPLAY_ORDER),
                    Objects.requireNonNullElse(request.active(), Boolean.TRUE), now, now);
            return requireSlugFree(slug, category.id())
                    .then(Mono.defer(() -> validateParent(category, null)))
                    .then(Mono.defer(() -> categoryRepository.create(category)))
                    .onErrorMap(UniqueConstraintViolationException.class,
                            error -> new CategoryAlreadyExistsException(slug))
                    .doOnNext(created -> log.atInfo().setMessage("Category created")
                            .addKeyValue("categoryId", created.id())
                            .addKeyValue("slug", created.slug())
                            .log())
                    .map(CategoryMapper::toLeafResponse);
        });
    }

    public Mono<CategoryResponse> update(String categoryId, UpdateCategoryRequest request) {
        return categoryRepository.findById(categoryId)
                .switchIfEmpty(Mono.error(() -> new CategoryNotFoundException(categoryId)))
                .flatMap(existing -> {
                    Category updated = new Category(existing.id(), request.parentId(), request.name().trim(),
                            request.slug(), Texts.trimToNull(request.description()), request.displayOrder(),
                            request.active(), existing.createdAt(), timeSource.now());
                    return requireSlugFree(updated.slug(), categoryId)
                            .then(Mono.defer(() -> validateParent(updated, existing)))
                            .then(Mono.defer(() -> categoryRepository.update(updated, existing.slug())))
                            .onErrorMap(UniqueConstraintViolationException.class,
                                    error -> new CategoryAlreadyExistsException(updated.slug()));
                })
                .flatMap(saved -> categoryRepository.findByParentId(saved.id())
                        .collectList()
                        .map(children -> CategoryMapper.toResponse(saved, CategoryMapper.toResponses(children),
                                null)));
    }

    public Mono<Void> delete(String categoryId) {
        return categoryRepository.findById(categoryId)
                .switchIfEmpty(Mono.error(() -> new CategoryNotFoundException(categoryId)))
                .flatMap(category -> Mono.zip(categoryRepository.existsByParentId(categoryId),
                                productRepository.existsByCategoryId(categoryId))
                        .flatMap(usage -> usage.getT1() || usage.getT2()
                                ? Mono.error(new CategoryNotEmptyException(
                                        "Category '" + categoryId + "' still has child categories or products."))
                                : categoryRepository.delete(category)))
                .doOnSuccess(ignored -> log.atInfo().setMessage("Category deleted")
                        .addKeyValue("categoryId", categoryId)
                        .log());
    }

    public Mono<Category> requireActiveLeaf(String categoryId) {
        return categoryRepository.findById(categoryId)
                .filter(Category::active)
                .switchIfEmpty(Mono.error(() -> new CategoryNotFoundException(categoryId)))
                .flatMap(category -> categoryRepository.existsByParentId(categoryId)
                        .flatMap(hasChildren -> hasChildren
                                ? Mono.error(new CategoryNotLeafException(categoryId))
                                : Mono.just(category)));
    }

    public Mono<Category> findById(String categoryId) {
        return categoryRepository.findById(categoryId);
    }

    public Mono<List<String>> resolveSubtreeIds(String categoryId) {
        return categoryRepository.findById(categoryId)
                .flatMap(category -> category.isTopLevel()
                        ? categoryRepository.findByParentId(category.id())
                                .map(Category::id)
                                .collectList()
                                .map(children -> Stream.concat(Stream.of(category.id()), children.stream()).toList())
                        : Mono.just(List.of(category.id())));
    }

    public Mono<List<String>> searchableCategoryIds(String categoryId) {
        if (categoryId == null) {
            return Mono.just(List.of());
        }
        return resolveSubtreeIds(categoryId)
                .flatMap(ids -> ids.size() > ProductRepository.MAX_IN_VALUES
                        ? Mono.error(new ValidationException(CATEGORY_PARAMETER, TOO_MANY_CHILDREN, categoryId))
                        : Mono.just(ids));
    }

    public Mono<Map<String, Category>> findAllById(Collection<String> categoryIds) {
        return categoryRepository.findAllById(categoryIds).collectMap(Category::id);
    }

    Mono<CategoryTrail> trail(String categoryId) {
        return categoryRepository.findById(categoryId)
                .flatMap(category -> breadcrumb(category).map(breadcrumb -> new CategoryTrail(category, breadcrumb)))
                .defaultIfEmpty(CategoryTrail.missing());
    }

    public Mono<List<CategoryRefResponse>> breadcrumb(Category category) {
        CategoryRefResponse self = CategoryMapper.toRef(category);
        if (category.isTopLevel()) {
            return Mono.just(List.of(self));
        }
        return categoryRepository.findById(category.parentId())
                .map(parent -> List.of(CategoryMapper.toRef(parent), self))
                .defaultIfEmpty(List.of(self));
    }

    private Mono<List<CategoryRefResponse>> activeBreadcrumb(Category category) {
        CategoryRefResponse self = CategoryMapper.toRef(category);
        if (category.isTopLevel()) {
            return Mono.just(List.of(self));
        }
        return categoryRepository.findById(category.parentId())
                .filter(Category::active)
                .map(parent -> List.of(CategoryMapper.toRef(parent), self));
    }

    private Mono<Void> requireSlugFree(String slug, String categoryId) {
        return categoryRepository.findSlugOwner(slug)
                .filter(owner -> !owner.equals(categoryId))
                .flatMap(owner -> Mono.<Void>error(new CategoryAlreadyExistsException(slug)));
    }

    private Mono<Void> validateParent(Category category, Category existing) {
        String parentId = category.parentId();
        if (parentId == null || (existing != null && parentId.equals(existing.parentId()))) {
            return Mono.empty();
        }
        if (parentId.equals(category.id())) {
            return Mono.error(new CategoryDepthExceededException(SELF_PARENT));
        }
        Mono<Void> parentChecks = categoryRepository.findById(parentId)
                .switchIfEmpty(Mono.error(() -> new CategoryNotFoundException(parentId)))
                .flatMap(parent -> parent.isTopLevel()
                        ? Mono.<Void>empty()
                        : Mono.error(new CategoryDepthExceededException(PARENT_NOT_TOP_LEVEL)));
        Mono<Void> childChecks = existing == null
                ? Mono.empty()
                : Mono.defer(() -> categoryRepository.existsByParentId(category.id()))
                        .flatMap(hasChildren -> hasChildren
                                ? Mono.<Void>error(new CategoryDepthExceededException(HAS_CHILDREN))
                                : Mono.empty());
        Mono<Void> productChecks = Mono.defer(() -> productRepository.existsByCategoryId(parentId))
                .flatMap(holdsProducts -> holdsProducts
                        ? Mono.<Void>error(new CategoryNotEmptyException(
                                "Category '" + parentId + "' holds products and cannot have child categories."))
                        : Mono.empty());
        return parentChecks.then(childChecks).then(productChecks);
    }
}
