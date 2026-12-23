package com.shopmcp.product.mapper;

import com.shopmcp.product.dto.response.CategoryRefResponse;
import com.shopmcp.product.dto.response.CategoryResponse;
import com.shopmcp.product.entity.Category;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class CategoryMapper {

    public static final Comparator<Category> DISPLAY_ORDER = Comparator.comparingInt(Category::displayOrder)
            .thenComparing(Category::name, String.CASE_INSENSITIVE_ORDER);

    private CategoryMapper() {
    }

    public static CategoryRefResponse toRef(Category category) {
        return new CategoryRefResponse(category.id(), category.name(), category.slug());
    }

    public static CategoryResponse toResponse(Category category, List<CategoryResponse> children,
                                              List<CategoryRefResponse> breadcrumb) {
        return new CategoryResponse(category.id(), category.parentId(), category.name(), category.slug(),
                category.description(), category.displayOrder(), category.active(), List.copyOf(children),
                breadcrumb, category.createdAt(), category.updatedAt());
    }

    public static CategoryResponse toLeafResponse(Category category) {
        return toResponse(category, List.of(), null);
    }

    public static List<CategoryResponse> toResponses(Collection<Category> categories) {
        return categories.stream().sorted(DISPLAY_ORDER).map(CategoryMapper::toLeafResponse).toList();
    }

    public static List<CategoryResponse> toTree(Collection<Category> categories) {
        Set<String> topLevelIds = categories.stream()
                .filter(Category::isTopLevel)
                .map(Category::id)
                .collect(Collectors.toSet());
        Map<String, List<Category>> childrenByParent = categories.stream()
                .filter(category -> !category.isTopLevel() && topLevelIds.contains(category.parentId()))
                .collect(Collectors.groupingBy(Category::parentId));
        return categories.stream()
                .filter(Category::isTopLevel)
                .sorted(DISPLAY_ORDER)
                .map(parent -> toResponse(parent,
                        toResponses(childrenByParent.getOrDefault(parent.id(), List.of())), null))
                .toList();
    }
}
