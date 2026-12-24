package com.shopmcp.product.service;

import static com.shopmcp.product.support.TestData.AUDIO;
import static com.shopmcp.product.support.TestData.NOW;
import static com.shopmcp.product.support.TestData.PRODUCT_ID;
import static com.shopmcp.product.support.TestData.USER_A;
import static com.shopmcp.product.support.TestData.VENDOR_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.shopmcp.product.client.ImageStorageClient;
import com.shopmcp.product.client.dto.StoreImageCommand;
import com.shopmcp.product.client.dto.StoredImage;
import com.shopmcp.product.config.GithubStorageProperties;
import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.Product;
import com.shopmcp.product.entity.ProductImage;
import com.shopmcp.product.exception.ImageLimitReachedException;
import com.shopmcp.product.exception.ImageNotFoundException;
import com.shopmcp.product.exception.ImageStorageException;
import com.shopmcp.product.exception.ImageTooLargeException;
import com.shopmcp.product.exception.InvalidImageException;
import com.shopmcp.product.exception.ProductNotFoundException;
import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.repository.ProductRepository;
import com.shopmcp.product.security.CurrentUser;
import com.shopmcp.product.support.TestData;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
class ProductImageServiceTest {

    private static final CurrentUser USER = TestData.vendorUser(USER_A);
    private static final int MAX_SIZE = 64;
    private static final StoredImage STORED = new StoredImage("products/path.jpg", "sha-1",
            "https://raw.githubusercontent.com/o/r/main/products/path.jpg");

    @Mock
    private VendorContextService vendorContextService;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ImageStorageClient imageStorageClient;
    @Mock
    private TimeSource timeSource;

    private ProductImageService service;
    private final AtomicReference<Product> stored = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        ProductProperties properties = new ProductProperties(Duration.ofSeconds(60), 5,
                new ProductProperties.Images(8, MAX_SIZE), TestData.WISHLIST);
        GithubStorageProperties github = new GithubStorageProperties("http://localhost", "https://raw", "token",
                "o", "r", "main", "products", Duration.ofSeconds(10), Duration.ofMillis(1));
        service = new ProductImageService(vendorContextService, new ImageValidator(properties), productRepository,
                imageStorageClient, timeSource, properties, github);
        lenient().when(timeSource.now()).thenReturn(NOW);
        lenient().when(vendorContextService.requireApprovedVendor(USER))
                .thenReturn(Mono.just(TestData.vendor(VENDOR_A, USER_A, "APPROVED")));
        lenient().when(productRepository.findByIdAndVendorId(eq(PRODUCT_ID), eq(VENDOR_A)))
                .thenAnswer(invocation -> Mono.justOrEmpty(stored.get()));
        lenient().when(productRepository.update(eq(PRODUCT_ID), any())).thenAnswer(invocation -> {
            UnaryOperator<Product> mutation = invocation.getArgument(1);
            return Mono.fromCallable(() -> {
                Product updated = mutation.apply(stored.get());
                stored.set(updated);
                return updated;
            });
        });
    }

    @Test
    void firstUploadBecomesPrimaryAndUsesVendorPath() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO));
        when(imageStorageClient.store(any())).thenReturn(Mono.just(STORED));

        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(TestData.jpegBytes(), "  Black  ")))
                .assertNext(response -> {
                    assertThat(response.primary()).isTrue();
                    assertThat(response.displayOrder()).isZero();
                    assertThat(response.contentType()).isEqualTo("image/jpeg");
                    assertThat(response.altText()).isEqualTo("Black");
                    assertThat(response.sizeBytes()).isEqualTo(TestData.jpegBytes().length);
                })
                .verifyComplete();

        ArgumentCaptor<StoreImageCommand> command = ArgumentCaptor.forClass(StoreImageCommand.class);
        verify(imageStorageClient).store(command.capture());
        assertThat(command.getValue().path()).startsWith("products/" + VENDOR_A + "/" + PRODUCT_ID + "/")
                .endsWith(".jpg");
    }

    @Test
    void laterUploadsAreAppendedAndNotPrimary() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO)
                .withImages(List.of(TestData.image("a", true, 0), TestData.image("b", false, 3))));
        when(imageStorageClient.store(any())).thenReturn(Mono.just(STORED));

        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(TestData.jpegBytes(), null)))
                .assertNext(response -> {
                    assertThat(response.primary()).isFalse();
                    assertThat(response.displayOrder()).isEqualTo(4);
                })
                .verifyComplete();
        assertThat(stored.get().images()).hasSize(3);
        assertThat(stored.get().images().stream().filter(ProductImage::primary)).hasSize(1);
    }

    @Test
    void fullProductIsRejectedBeforeStorage() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withImages(images(8)));

        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(TestData.jpegBytes(), null)))
                .expectError(ImageLimitReachedException.class)
                .verify();
        verify(imageStorageClient, never()).store(any());
    }

    @Test
    void lostRaceDeletesStoredFileAndConflicts() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withImages(images(7)));
        when(imageStorageClient.store(any())).thenAnswer(invocation -> {
            stored.set(stored.get().withImages(images(8)));
            return Mono.just(STORED);
        });
        when(imageStorageClient.delete(eq(STORED.path()), eq(STORED.sha()), anyString())).thenReturn(Mono.empty());

        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(TestData.jpegBytes(), null)))
                .expectError(ImageLimitReachedException.class)
                .verify();
        verify(imageStorageClient).delete(eq(STORED.path()), eq(STORED.sha()), anyString());
    }

    @Test
    void nonImageBytesAreInvalid() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO));

        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload("GIF89a-not-allowed".getBytes(), null)))
                .expectError(InvalidImageException.class)
                .verify();
        verify(imageStorageClient, never()).store(any());
    }

    @Test
    void emptyFileIsInvalid() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO));

        StepVerifier.create(service.upload(USER, PRODUCT_ID, new ImageUploadCommand(Flux.empty(), null)))
                .expectError(InvalidImageException.class)
                .verify();
    }

    @Test
    void oversizedFileIsTooLarge() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO));
        byte[] big = new byte[MAX_SIZE + 1];
        System.arraycopy(TestData.jpegBytes(), 0, big, 0, TestData.jpegBytes().length);

        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(big, null)))
                .expectError(ImageTooLargeException.class)
                .verify();
    }

    @Test
    void tooLongAltTextFailsValidation() {
        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(TestData.jpegBytes(), "x".repeat(256))))
                .expectError(ValidationException.class)
                .verify();
    }

    @Test
    void uploadToForeignProductIsNotFound() {
        StepVerifier.create(service.upload(USER, PRODUCT_ID, upload(TestData.jpegBytes(), null)))
                .expectError(ProductNotFoundException.class)
                .verify();
    }

    @Test
    void deletingPrimaryPromotesLowestDisplayOrder() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withImages(List.of(
                TestData.image("a", true, 0), TestData.image("c", false, 2), TestData.image("b", false, 1))));
        when(imageStorageClient.delete(eq("products/a.jpg"), eq("sha-a"), anyString())).thenReturn(Mono.empty());

        StepVerifier.create(service.delete(USER, PRODUCT_ID, "a")).verifyComplete();

        assertThat(stored.get().images()).extracting(ProductImage::id).containsExactly("b", "c");
        assertThat(stored.get().primaryImage()).map(ProductImage::id).contains("b");
    }

    @Test
    void storageFailureOnDeleteKeepsTheImage() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withImages(List.of(TestData.image("a", true, 0))));
        when(imageStorageClient.delete(anyString(), anyString(), anyString()))
                .thenReturn(Mono.error(new ImageStorageException()));

        StepVerifier.create(service.delete(USER, PRODUCT_ID, "a"))
                .expectError(ImageStorageException.class)
                .verify();
        assertThat(stored.get().images()).hasSize(1);
        verify(productRepository, never()).update(any(), any());
    }

    @Test
    void deletingUnknownImageIsNotFound() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO));

        StepVerifier.create(service.delete(USER, PRODUCT_ID, "missing"))
                .expectError(ImageNotFoundException.class)
                .verify();
    }

    @Test
    void setPrimaryKeepsExactlyOnePrimary() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withImages(List.of(
                TestData.image("a", true, 0), TestData.image("b", false, 1))));

        StepVerifier.create(service.setPrimary(USER, PRODUCT_ID, "b"))
                .assertNext(response -> assertThat(response.primary()).isTrue())
                .verifyComplete();
        assertThat(stored.get().images().stream().filter(ProductImage::primary).map(ProductImage::id))
                .containsExactly("b");
    }

    @Test
    void setPrimaryOnCurrentPrimaryWritesNothing() {
        stored.set(TestData.product(PRODUCT_ID, VENDOR_A, AUDIO).withImages(List.of(TestData.image("a", true, 0))));

        StepVerifier.create(service.setPrimary(USER, PRODUCT_ID, "a"))
                .assertNext(response -> assertThat(response.primary()).isTrue())
                .verifyComplete();
        verify(productRepository, never()).update(any(), any());
    }

    private static List<ProductImage> images(int count) {
        return IntStream.range(0, count).mapToObj(index -> TestData.image("img-" + index, index == 0, index))
                .toList();
    }

    private static ImageUploadCommand upload(byte[] bytes, String altText) {
        DataBuffer buffer = DefaultDataBufferFactory.sharedInstance.wrap(bytes);
        return new ImageUploadCommand(Flux.just(buffer), altText);
    }
}
