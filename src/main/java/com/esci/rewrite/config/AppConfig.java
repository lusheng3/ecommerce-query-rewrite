package com.esci.rewrite.config;

import java.nio.file.Path;

/**
 * Paths and runtime settings. Environment variables override defaults so that
 * the same jar works on a laptop, in CI, and in the demo.
 */
public record AppConfig(Path examplesPath, Path productsPath, Path reportsDir) {

    public static AppConfig defaults() {
        return new AppConfig(
                path("ESCI_EXAMPLES", "data/raw/shopping_queries_dataset_examples.jsonl"),
                path("ESCI_PRODUCTS", "data/raw/shopping_queries_dataset_products.jsonl"),
                path("ESCI_REPORTS", "reports")
        );
    }

    private static Path path(String envKey, String fallback) {
        String value = System.getenv(envKey);
        return Path.of(value == null || value.isBlank() ? fallback : value);
    }
}
