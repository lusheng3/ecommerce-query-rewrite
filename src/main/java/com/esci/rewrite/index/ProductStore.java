package com.esci.rewrite.index;

import com.esci.rewrite.model.ProductDoc;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Locale-scoped product lookup used by hard filters and dense retrieval. */
public final class ProductStore {

    private final String locale;
    private final Map<String, ProductDoc> byId = new ConcurrentHashMap<>();
    private final Map<String, String> searchable = new ConcurrentHashMap<>();

    public ProductStore(String locale) {
        this.locale = locale;
    }

    public void add(ProductDoc product) {
        byId.put(product.productId(), product);
        searchable.put(product.productId(), join(product));
    }

    public void addAll(Collection<ProductDoc> products) {
        for (ProductDoc product : products) {
            add(product);
        }
    }

    public ProductDoc get(String productId) {
        return byId.get(productId);
    }

    public String searchableText(String productId) {
        return searchable.getOrDefault(productId, "");
    }

    public Collection<ProductDoc> all() {
        return byId.values();
    }

    public int size() {
        return byId.size();
    }

    public String locale() {
        return locale;
    }

    private static String join(ProductDoc product) {
        return (product.title() + " " + product.description() + " " + product.brand() + " " + product.color())
                .toLowerCase(java.util.Locale.ROOT);
    }
}
