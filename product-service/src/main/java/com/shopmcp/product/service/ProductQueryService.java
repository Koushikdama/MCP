package com.shopmcp.product.service;

import com.shopmcp.product.client.dto.AvailabilityDto;
import com.shopmcp.product.client.dto.VendorSummaryDto;
import com.shopmcp.product.dto.request.ProductSearchCriteria;
import com.shopmcp.product.dto.response.AvailabilityResponse;
import com.shopmcp.product.dto.response.PageResponse;
import com.shopmcp.product.dto.response.ProductDetailResponse;
import com.shopmcp.product.dto.response.ProductSummaryResponse;
import com.shopmcp.product.entity.Category;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.mapper.ProductMapper;
import com.shopmcp.product.repository.ProductFilter;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.repository.ProductSortField;
import com.shopmcp.product.util.Money;
import com.shopmcp.product.web.PageQuery;
import com.shopmcp.product.web.SortQuery;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class ProductQueryService {

    private static final String SORT_PARAMETER = "sort";
    private static final String PRICE_SORT_REQUIRED = "must sort by price when minPrice or maxPrice is set";

    private final ProductRepository productRepository;
    private final CategoryService categoryService;
    private final CatalogEnrichmentService enrichmentService;

    public ProductQueryService(ProductRepository productRepository, CategoryService categoryService,
                               CatalogEnrichmentService enrichmentService) {
        this.productRepository = productRepository;
        this.categoryService = categoryService;
        this.enrichmentService = enrichmentService;
    }

    public Mono<PageResponse<ProductSummaryResponse>> search(ProductSearchCriteria criteria, CatalogViewer viewer) {
        return Mono.defer(() -> {
            CatalogView view = viewer.viewOf(criteria.vendorId());
            PageQuery page = PageQuery.of(criteria.page(), criteria.size());
            boolean priceRange = criteria.minPrice() != null || criteria.maxPrice() != null;
            SortQuery sort = resolveSort(criteria.sort(), priceRange, view);
            KeywordFilter keyword = KeywordFilter.of(criteria.q());
            if (keyword.matchesNothing()) {
                return Mono.just(PageResponse.<ProductSummaryResponse>of(List.of(), page, 0));
            }
            return categoryService.searchableCategoryIds(criteria.categoryId())
                    .flatMap(categoryIds -> {
                        ProductFilter filter = filter(criteria, keyword.token(), categoryIds, view);
                        return Mono.zip(productRepository.search(filter, ProductSorts.field(sort), sort.descending(),
                                        page).collectList(), productRepository.count(filter))
                                .flatMap(result -> summaries(result.getT1(), view)
                                        .map(content -> PageResponse.of(content, page, result.getT2())));
                    })
                    .defaultIfEmpty(PageResponse.of(List.of(), page, 0));
        });
    }

    public Mono<ProductDetailResponse> findById(String productId, CatalogViewer viewer) {
        return productRepository.findById(productId)
                .filter(product -> viewer.viewOf(product.vendorId()).isFull() || product.isPubliclyVisible())
                .switchIfEmpty(Mono.error(() -> new ProductNotFoundException(productId)))
                .flatMap(product -> Mono.zip(categoryService.trail(product.categoryId()),
                                enrichmentService.vendorsById(List.of(product.vendorId())),
                                enrichmentService.availabilityById(List.of(product.id())))
                        .map(parts -> detail(product, parts.getT1(), parts.getT2().get(product.vendorId()),
                                availability(product.id(), parts.getT3()), viewer.viewOf(product.vendorId()))));
    }

    private Mono<List<ProductSummaryResponse>> summaries(List<Product> products, CatalogView view) {
        if (products.isEmpty()) {
            return Mono.just(List.of());
        }
        List<String> productIds = products.stream().map(Product::id).toList();
        return Mono.zip(categoryService.findAllById(products.stream().map(Product::categoryId).toList()),
                        enrichmentService.vendorsById(products.stream().map(Product::vendorId).toList()),
                        enrichmentService.availabilityById(productIds))
                .map(parts -> products.stream()
                        .map(product -> summary(product, parts.getT1(), parts.getT2(), parts.getT3(), view))
                        .toList());
    }

    private static ProductFilter filter(ProductSearchCriteria criteria, String token, List<String> categoryIds,
                                        CatalogView view) {
        Long minPrice = minorUnits(criteria.minPrice());
        Long maxPrice = minorUnits(criteria.maxPrice());
        return view.isFull()
                ? ProductFilter.managed(token, categoryIds, criteria.vendorId(), criteria.status(), minPrice,
                        maxPrice)
                : ProductFilter.visible(token, categoryIds, criteria.vendorId(), minPrice, maxPrice);
    }

    private static ProductSummaryResponse summary(Product product, Map<String, Category> categories,
                                                  Map<String, VendorSummaryDto> vendors,
                                                  Optional<Map<String, AvailabilityDto>> availability,
                                                  CatalogView view) {
        Category category = categories.get(product.categoryId());
        VendorSummaryDto vendor = vendors.get(product.vendorId());
        Boolean inStock = availability(product.id(), availability).inStock();
        return view.isFull()
                ? ProductMapper.toFullSummary(product, category, vendor, inStock)
                : ProductMapper.toSummary(product, category, vendor, inStock);
    }

    private static ProductDetailResponse detail(Product product, CategoryTrail trail, VendorSummaryDto vendor,
                                                AvailabilityResponse availability, CatalogView view) {
        return view.isFull()
                ? ProductMapper.toFullDetail(product, trail.category(), trail.breadcrumb(), vendor, availability)
                : ProductMapper.toDetail(product, trail.category(), trail.breadcrumb(), vendor, availability);
    }

    private static AvailabilityResponse availability(String productId,
                                                     Optional<Map<String, AvailabilityDto>> availability) {
        return availability
                .map(byProduct -> Optional.ofNullable(byProduct.get(productId))
                        .map(dto -> new AvailabilityResponse(dto.availableQuantity(), dto.inStock()))
                        .orElseGet(AvailabilityResponse::none))
                .orElseGet(AvailabilityResponse::unknown);
    }

    private static SortQuery resolveSort(String sort, boolean priceRange, CatalogView view) {
        Set<String> allowedFields = view.isFull() ? ProductSorts.MANAGED_FIELDS : ProductSorts.PUBLIC_FIELDS;
        if (!priceRange) {
            return SortQuery.parse(sort, allowedFields, ProductSorts.NEWEST_FIRST);
        }
        SortQuery resolved = SortQuery.parse(sort, allowedFields, ProductSorts.CHEAPEST_FIRST);
        if (!ProductSortField.PRICE.apiName().equals(resolved.field())) {
            throw new ValidationException(SORT_PARAMETER, PRICE_SORT_REQUIRED, sort);
        }
        return resolved;
    }

    private static Long minorUnits(BigDecimal amount) {
        return amount == null ? null : Money.toMinorUnits(amount);
    }
}
