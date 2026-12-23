package com.shopmcp.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shopmcp.product.exception.ValidationException;
import org.junit.jupiter.api.Test;

class SlugGeneratorTest {

    private final SlugGenerator generator = new SlugGenerator();

    @Test
    void productSlugAppendsIdPrefix() {
        assertThat(generator.productSlug("boAt Airdopes 141", "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f"))
                .isEqualTo("boat-airdopes-141-9f1c2d");
    }

    @Test
    void categorySlugFoldsAccentsAndSymbols() {
        assertThat(generator.categorySlug("Men's Footwear")).isEqualTo("men-s-footwear");
        assertThat(generator.categorySlug("  Café & Crème  ")).isEqualTo("cafe-creme");
    }

    @Test
    void categorySlugWithoutLettersFails() {
        assertThatThrownBy(() -> generator.categorySlug("!!!")).isInstanceOf(ValidationException.class);
    }

    @Test
    void longProductNamesAreTruncated() {
        String slug = generator.productSlug("a".repeat(300), "9f1c2d3e-4b5a-4c6d-8e7f-0a1b2c3d4e5f");
        assertThat(slug).hasSize(SlugGenerator.PRODUCT_SLUG_MAX).endsWith("-9f1c2d");
    }
}
