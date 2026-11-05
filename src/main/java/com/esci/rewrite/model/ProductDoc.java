package com.esci.rewrite.model;

/**
 * A catalog product document.
 */
public record ProductDoc(
        String productId,
        String locale,
        String title,
        String description,
        String brand,
        String color
) {
    public ProductDoc {
        productId = safe(productId);
        locale = safe(locale);
        title = safe(title);
        description = safe(description);
        brand = safe(brand);
        color = safe(color);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
