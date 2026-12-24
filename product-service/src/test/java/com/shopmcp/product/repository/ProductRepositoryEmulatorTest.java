package com.shopmcp.product.repository;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static com.shopmcp.product.support.TestData.VENDOR_B;
import static com.shopmcp.product.support.TestData.WEARABLES;
import static org.assertj.core.api.Assertions.assertThat;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductAttribute;
import com.shopmcp.product.entity.ProductRating;
import com.shopmcp.product.entity.ProductStatus;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.support.EmulatorSupport;
import com.shopmcp.product.support.TestData;
import com.shopmcp.product.util.Ids;
import com.shopmcp.product.web.PageQuery;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@EnabledIfEnvironmentVariable(named = EmulatorSupport.EMULATOR_HOST_VARIABLE, matches = ".+")
class ProductRepositoryEmulatorTest {

    private static final String PROJECT_ID = "demo-product-repository";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final PageQuery FIRST_PAGE = PageQuery.of(0, 20);
    private static Firestore firestore;

    private final ProductRepository repository = new ProductRepository(firestore);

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
    void storesAndReadsProductWithEmbeddedImagesAndAttributes() {
        Product product = TestData.product(Ids.newId(), VENDOR_A, AUDIO)
                .withImages(List.of(TestData.image("img-2", false, 1), TestData.image("img-1", true, 0)));

        StepVerifier.create(repository.create(product).then(repository.findById(product.id())))
                .assertNext(stored -> {
                    assertThat(stored.price()).isEqualByComparingTo("1299.00");
                    assertThat(stored.mrp()).isEqualByComparingTo("4490.00");
                    assertThat(stored.createdAt()).isEqualTo(NOW);
                    assertThat(stored.attributes()).containsExactly(new ProductAttribute("Color", "Bold Black"));
                    assertThat(stored.images()).extracting("id").containsExactly("img-1", "img-2");
                    assertThat(stored.primaryImage()).hasValueSatisfying(image -> assertThat(image.id())
                            .isEqualTo("img-1"));
                })
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findByIdAndVendorId(product.id(), VENDOR_B))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void skuIsUniquePerVendor() {
        Product first = product("ACME-1", "Acme Earbuds", VENDOR_A, AUDIO, "999.00", ProductStatus.ACTIVE, true, 0);
        Product sameSku = product("ACME-1", "Other Earbuds", VENDOR_A, AUDIO, "999.00", ProductStatus.ACTIVE, true, 1);
        Product otherVendor = product("ACME-1", "Third Earbuds", VENDOR_B, AUDIO, "999.00", ProductStatus.ACTIVE,
                true, 2);

        StepVerifier.create(repository.create(first)).expectNextCount(1).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.create(sameSku))
                .expectErrorSatisfies(error -> assertThat(error).isInstanceOfSatisfying(
                        UniqueConstraintViolationException.class,
                        violation -> assertThat(violation.violates(ProductRepository.SKU_CONSTRAINT)).isTrue()))
                .verify(TIMEOUT);
        StepVerifier.create(repository.create(otherVendor)).expectNextCount(1).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.existsByVendorIdAndSku(VENDOR_A, "ACME-1"))
                .expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findById(sameSku.id())).expectComplete().verify(TIMEOUT);
    }

    @Test
    void deleteReleasesSkuAndSlug() {
        Product product = product("ACME-2", "Acme Watch", VENDOR_A, WEARABLES, "2999.00", ProductStatus.ACTIVE, true,
                0);

        StepVerifier.create(repository.create(product).then(repository.delete(product))
                        .then(repository.existsByVendorIdAndSku(VENDOR_A, "ACME-2")))
                .expectNext(false).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.create(product)).expectNextCount(1).expectComplete().verify(TIMEOUT);
    }

    @Test
    void publicSearchAppliesVisibilityKeywordCategoryAndVendor() {
        seedCatalog();

        StepVerifier.create(names(ProductFilter.visible(null, List.of(), null, null, null), ProductSortField.CREATED_AT,
                        true))
                .expectNext(List.of("Fitness Watch", "Bass Earbuds Pro", "Acme Earbuds Lite"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.visible("earb", List.of(), null, null, null),
                        ProductSortField.NAME, false))
                .expectNext(List.of("Acme Earbuds Lite", "Bass Earbuds Pro"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.visible(null, List.of(WEARABLES), null, null, null),
                        ProductSortField.CREATED_AT, true))
                .expectNext(List.of("Fitness Watch"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.visible(null, List.of(AUDIO, WEARABLES), VENDOR_B, null, null),
                        ProductSortField.CREATED_AT, true))
                .expectNext(List.of("Bass Earbuds Pro"))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void publicSearchFiltersPriceRangeSortedByPrice() {
        seedCatalog();

        StepVerifier.create(names(ProductFilter.visible(null, List.of(), null, 100_000L, 300_000L),
                        ProductSortField.PRICE, false))
                .expectNext(List.of("Acme Earbuds Lite", "Fitness Watch"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.visible(null, List.of(), null, 150_000L, null),
                        ProductSortField.PRICE, true))
                .expectNext(List.of("Bass Earbuds Pro", "Fitness Watch"))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void paginatesAndCounts() {
        seedCatalog();
        ProductFilter visible = ProductFilter.visible(null, List.of(), null, null, null);

        StepVerifier.create(repository.search(visible, ProductSortField.CREATED_AT, false, PageQuery.of(1, 2))
                        .map(Product::name).collectList())
                .expectNext(List.of("Fitness Watch"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.count(visible)).expectNext(3L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.count(ProductFilter.managed(null, List.of(), VENDOR_A, null)))
                .expectNext(4L).expectComplete().verify(TIMEOUT);
    }

    @Test
    void managedSearchMatchesSkuAndStatus() {
        seedCatalog();

        StepVerifier.create(names(ProductFilter.managed("hidden", List.of(), VENDOR_A, null),
                        ProductSortField.UPDATED_AT, true))
                .expectNext(List.of("Hidden Speaker"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.managed(null, List.of(), VENDOR_A, ProductStatus.INACTIVE),
                        ProductSortField.CREATED_AT, true))
                .expectNext(List.of("Acme Old Earbuds", "Hidden Speaker"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.managed("sku", List.of(), VENDOR_B, null),
                        ProductSortField.CREATED_AT, true))
                .expectNext(List.of("Bass Earbuds Pro", "Suspended Store Band"))
                .expectComplete().verify(TIMEOUT);
    }

    @Test
    void updateAppliesMutationAndPropagatesDomainErrors() {
        Product product = TestData.product(Ids.newId(), VENDOR_A, AUDIO);
        StepVerifier.create(repository.create(product)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        StepVerifier.create(repository.update(product.id(), current -> current.withStatus(ProductStatus.INACTIVE,
                        NOW.plusSeconds(60))))
                .assertNext(updated -> assertThat(updated.version()).isEqualTo(1L))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.update(product.id(), current -> {
                    throw new ProductNotFoundException(current.id());
                }))
                .expectError(ProductNotFoundException.class)
                .verify(TIMEOUT);
        StepVerifier.create(repository.update(Ids.newId(), current -> current)).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.findById(product.id()).map(Product::status))
                .expectNext(ProductStatus.INACTIVE).expectComplete().verify(TIMEOUT);
    }

    @Test
    void moderatedDeactivationIsStoredAndClearedByModeratedActivation() {
        Product product = TestData.product(Ids.newId(), VENDOR_A, AUDIO);
        StepVerifier.create(repository.create(product)).expectNextCount(1).expectComplete().verify(TIMEOUT);

        for (ProductStatus status : List.of(ProductStatus.INACTIVE, ProductStatus.ACTIVE)) {
            StepVerifier.create(repository.update(product.id(), current -> current.withModeratedStatus(status, NOW))
                            .then(repository.findById(product.id())))
                    .assertNext(stored -> {
                        assertThat(stored.status()).isEqualTo(status);
                        assertThat(stored.deactivatedByAdmin()).isEqualTo(status == ProductStatus.INACTIVE);
                    })
                    .expectComplete().verify(TIMEOUT);
        }
    }

    @Test
    void vendorVisibilityUpdateIsIdempotent() {
        seedCatalog();

        StepVerifier.create(repository.updateVendorActive(VENDOR_A, false, NOW.plusSeconds(60)))
                .expectNext(4L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.updateVendorActive(VENDOR_A, false, NOW.plusSeconds(120)))
                .expectNext(0L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(ProductFilter.visible(null, List.of(), null, null, null), ProductSortField.NAME,
                        false))
                .expectNext(List.of("Bass Earbuds Pro"))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.updateVendorActive(VENDOR_B, true, NOW.plusSeconds(180)))
                .expectNext(1L).expectComplete().verify(TIMEOUT);
    }

    @Test
    void findsManyByIdAndChecksCategoryUsage() {
        List<Product> seeded = seedCatalog();

        StepVerifier.create(repository.findAllById(List.of(seeded.get(0).id(), Ids.newId(), seeded.get(1).id()))
                        .map(Product::id).collectList())
                .assertNext(ids -> assertThat(ids).containsExactlyInAnyOrder(seeded.get(0).id(), seeded.get(1).id()))
                .expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.existsByCategoryId(WEARABLES)).expectNext(true).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.existsByCategoryId(Ids.newId())).expectNext(false).expectComplete()
                .verify(TIMEOUT);
    }

    @Test
    void excludesOneVendorAndFiltersByCreationTime() {
        seedCatalog();
        ProductFilter shop = ProductFilter.visible(null, List.of(), null, null, null).excludingVendor(VENDOR_A);
        ProductFilter priced = ProductFilter.visible(null, List.of(AUDIO, WEARABLES), null, 100_000L, 900_000L)
                .excludingVendor(VENDOR_A);
        ProductFilter recent = ProductFilter.managed(null, List.of(), VENDOR_A, null)
                .createdBetween(NOW.plusSeconds(60), NOW.plusSeconds(240));

        StepVerifier.create(names(shop, ProductSortField.CREATED_AT, true))
                .expectNext(List.of("Bass Earbuds Pro")).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.count(shop)).expectNext(1L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(priced, ProductSortField.PRICE, false))
                .expectNext(List.of("Bass Earbuds Pro")).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.count(priced)).expectNext(1L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(names(recent, ProductSortField.CREATED_AT, true))
                .expectNext(List.of("Hidden Speaker", "Fitness Watch")).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countByStatus(VENDOR_A, ProductStatus.INACTIVE))
                .expectNext(2L).expectComplete().verify(TIMEOUT);
        StepVerifier.create(repository.countByStatus(null, ProductStatus.ACTIVE))
                .expectNext(4L).expectComplete().verify(TIMEOUT);
    }

    private Mono<List<String>> names(ProductFilter filter, ProductSortField sort, boolean descending) {
        return repository.search(filter, sort, descending, FIRST_PAGE).map(Product::name).collectList();
    }

    private List<Product> seedCatalog() {
        List<Product> products = List.of(
                product("ACME-LITE", "Acme Earbuds Lite", VENDOR_A, AUDIO, "1299.00", ProductStatus.ACTIVE, true, 0),
                product("BASS-SKU", "Bass Earbuds Pro", VENDOR_B, AUDIO, "4999.00", ProductStatus.ACTIVE, true, 1),
                product("ACME-FIT", "Fitness Watch", VENDOR_A, WEARABLES, "2499.00", ProductStatus.ACTIVE, true, 2),
                product("ACME-HIDDEN", "Hidden Speaker", VENDOR_A, AUDIO, "1999.00", ProductStatus.INACTIVE, true, 3),
                product("BAND-SKU", "Suspended Store Band", VENDOR_B, WEARABLES, "799.00", ProductStatus.ACTIVE,
                        false, 0),
                product("ACME-OLD", "Acme Old Earbuds", VENDOR_A, AUDIO, "499.00", ProductStatus.INACTIVE, true, 4));
        StepVerifier.create(Flux.fromIterable(products).concatMap(repository::create).then())
                .expectComplete().verify(TIMEOUT);
        return products;
    }

    private static Product product(String sku, String name, String vendorId, String categoryId, String price,
                                   ProductStatus status, boolean vendorActive, int minutesAfterNow) {
        String id = Ids.newId();
        BigDecimal amount = new BigDecimal(price);
        return new Product(id, vendorId, categoryId, sku, name, sku.toLowerCase() + "-" + id.substring(0, 6), null,
                "Acme", amount, amount, "INR", status, vendorActive, false, List.of(), List.of(), 0L,
                NOW.plusSeconds(minutesAfterNow * 60L), NOW.plusSeconds(minutesAfterNow * 60L), ProductRating.NONE);
    }
}
