package com.esci.rewrite.model;

/**
 * A single judged (query, product) pair from ESCI.
 */
public record JudgedProduct(String productId, EsciLabel label) {
    public JudgedProduct {
        productId = productId == null ? "" : productId;
        label = label == null ? EsciLabel.I : label;
    }
}
