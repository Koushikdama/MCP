package com.shopmcp.vendor.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SlugGeneratorTest {

    private final SlugGenerator slugGenerator = new SlugGenerator();

    @Test
    void lowerCasesAndJoinsWordsWithDashes() {
        assertThat(slugGenerator.slugify("Kaveri Handlooms")).isEqualTo("kaveri-handlooms");
    }

    @Test
    void stripsAccentsAndPunctuation() {
        assertThat(slugGenerator.slugify("Café & Co., Ltd.")).isEqualTo("cafe-co-ltd");
    }

    @Test
    void differentlyWrittenNamesShareSlug() {
        assertThat(slugGenerator.slugify("Acme-Audio")).isEqualTo(slugGenerator.slugify("ACME audio"));
    }
}
