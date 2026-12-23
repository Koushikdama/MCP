package com.shopmcp.product.service;

import com.shopmcp.product.exception.ValidationException;
import com.shopmcp.product.validation.ProductConstraints;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SlugGenerator {

    static final int PRODUCT_SLUG_MAX = 220;
    static final int ID_SUFFIX_LENGTH = 6;
    private static final String SEPARATOR = "-";
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");
    private static final Pattern EDGE_SEPARATORS = Pattern.compile("(^-+)|(-+$)");

    public String categorySlug(String name) {
        String slug = truncate(slugify(name), ProductConstraints.CATEGORY_SLUG_MAX);
        if (slug.isEmpty()) {
            throw new ValidationException("slug", "must be provided because name has no letters or digits", name);
        }
        return slug;
    }

    public String productSlug(String name, String productId) {
        String suffix = productId.substring(0, ID_SUFFIX_LENGTH);
        String base = truncate(slugify(name), PRODUCT_SLUG_MAX - ID_SUFFIX_LENGTH - SEPARATOR.length());
        return base.isEmpty() ? suffix : base + SEPARATOR + suffix;
    }

    private static String slugify(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        String ascii = DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
        String dashed = NON_ALPHANUMERIC.matcher(ascii).replaceAll(SEPARATOR);
        return EDGE_SEPARATORS.matcher(dashed).replaceAll("");
    }

    private static String truncate(String slug, int maxLength) {
        String truncated = slug.length() > maxLength ? slug.substring(0, maxLength) : slug;
        return EDGE_SEPARATORS.matcher(truncated).replaceAll("");
    }
}
