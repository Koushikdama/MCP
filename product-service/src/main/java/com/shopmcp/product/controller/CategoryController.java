package com.shopmcp.product.controller;

import com.shopmcp.product.config.OpenApiConfig;
import com.shopmcp.product.dto.response.CategoryResponse;
import com.shopmcp.product.service.CategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.hibernate.validator.constraints.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/categories")
@Tag(name = "categories")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    @Operation(summary = "Active category tree", description = "Top-level categories with their active children.")
    public Flux<CategoryResponse> listTree() {
        return categoryService.findActiveTree();
    }

    @GetMapping("/{categoryId}")
    @Operation(summary = "Get category", description = "One active category with children and breadcrumb.")
    public Mono<CategoryResponse> getById(@PathVariable @UUID String categoryId) {
        return categoryService.findActiveById(categoryId);
    }
}
