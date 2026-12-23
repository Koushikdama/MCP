package com.shopmcp.product.controller;

import com.shopmcp.product.config.OpenApiConfig;
import com.shopmcp.product.dto.request.CreateCategoryRequest;
import com.shopmcp.product.dto.request.UpdateCategoryRequest;
import com.shopmcp.product.dto.response.CategoryResponse;
import com.shopmcp.product.service.CategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import org.hibernate.validator.constraints.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/categories")
@Tag(name = "category-management")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class CategoryManagementController {

    private static final String CATEGORY_LOCATION = "/api/categories/";

    private static final String CATEGORY_ID = "categoryId";

    private final CategoryService categoryService;

    public CategoryManagementController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @PostMapping
    @Operation(summary = "Create category", description = "Creates a top-level or child category.")
    public Mono<ResponseEntity<CategoryResponse>> create(@Valid @RequestBody CreateCategoryRequest request) {
        return categoryService.create(request)
                .map(category -> ResponseEntity.created(URI.create(CATEGORY_LOCATION + category.id()))
                        .body(category));
    }

    @PutMapping("/{categoryId}")
    @Operation(summary = "Update category", description = "Replaces the category's fields.")
    public Mono<CategoryResponse> update(@PathVariable String categoryId,
                                         @Valid @RequestBody UpdateCategoryRequest request) {
        return PathIds.uuid(CATEGORY_ID, categoryId).flatMap(id -> categoryService.update(id, request));
    }

    @DeleteMapping("/{categoryId}")
    @Operation(summary = "Delete category", description = "Deletes a category without children or products.")
    public Mono<ResponseEntity<Void>> delete(@PathVariable @UUID String categoryId) {
        return categoryService.delete(categoryId)
                .then(Mono.fromSupplier(() -> ResponseEntity.noContent().build()));
    }
}
