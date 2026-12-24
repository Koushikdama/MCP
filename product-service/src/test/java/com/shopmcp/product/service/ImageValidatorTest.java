package com.shopmcp.product.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shopmcp.product.config.ProductProperties;
import com.shopmcp.product.entity.ImageType;
import com.shopmcp.product.support.TestData;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ImageValidatorTest {

    private final ImageValidator validator = new ImageValidator(new ProductProperties(Duration.ofSeconds(60), 5,
            new ProductProperties.Images(8, 2_097_152), TestData.WISHLIST));

    @Test
    void detectsJpegPngAndWebp() {
        assertThat(validator.detectType(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00}))
                .contains(ImageType.JPEG);
        assertThat(validator.detectType(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A}))
                .contains(ImageType.PNG);
        assertThat(validator.detectType(new byte[] {0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 0x57, 0x45, 0x42, 0x50}))
                .contains(ImageType.WEBP);
    }

    @Test
    void rejectsOtherFormatsAndShortInput() {
        assertThat(validator.detectType("GIF89a".getBytes())).isEmpty();
        assertThat(validator.detectType(new byte[] {0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4, 0x41, 0x56, 0x49, 0x20}))
                .isEmpty();
        assertThat(validator.detectType(new byte[] {(byte) 0xFF, (byte) 0xD8})).isEmpty();
        assertThat(validator.detectType(new byte[0])).isEmpty();
    }
}
