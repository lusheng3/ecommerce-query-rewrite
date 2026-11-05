package com.esci.rewrite.index;

import com.esci.rewrite.model.ProductDoc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Offline "dense" retriever.
 *
 * <p>Without an embedding API, this uses hashed character n-grams with TF-IDF
 * cosine similarity. It is a distributed lexical representation, not a neural
 * embedding: it captures sub-word overlap (useful for typos and Japanese) but
 * not true synonymy. The report names it "hashed char-ngram dense" and treats
 * it as the second retrieval signal in the hybrid, not as a semantic model.
 */
public final class DenseIndex {

    private static final int DIMENSIONS = 1 << 18;
    private static final int MIN_N = 3;
    private static final int MAX_N = 5;

    public record ScoredDoc(String productId, float score) {
    }

    private record Posting(String productId, float weight) {
    }

    private final String locale;
    private final Map<Integer, List<Posting>> postings = new HashMap<>();
    private final Map<String, Float> norms = new HashMap<>();
    private final Map<String, String> productText = new HashMap<>();

    public DenseIndex(String locale) {
        this.locale = locale;
    }

    public void addAll(List<ProductDoc> products) {
        Map<Integer, Float> documentFrequency = new HashMap<>();
        List<Map<Integer, Float>> termFrequencies = new ArrayList<>(products.size());

        for (ProductDoc product : products) {
            String text = normalize(product.title() + " " + product.brand() + " " + product.color());
            productText.put(product.productId(), text);
            Map<Integer, Float> tf = termFrequency(text);
            termFrequencies.add(tf);
            for (Integer term : tf.keySet()) {
                documentFrequency.merge(term, 1.0f, Float::sum);
            }
        }

        int documentCount = Math.max(1, products.size());
        for (int docIndex = 0; docIndex < products.size(); docIndex++) {
            ProductDoc product = products.get(docIndex);
            Map<Integer, Float> tf = termFrequencies.get(docIndex);
            double norm = 0.0;
            for (Map.Entry<Integer, Float> entry : tf.entrySet()) {
                double idf = Math.log((documentCount + 1.0) / (documentFrequency.get(entry.getKey()) + 1.0)) + 1.0;
                double weight = entry.getValue() * idf;
                norm += weight * weight;
                postings.computeIfAbsent(entry.getKey(), key -> new ArrayList<>())
                        .add(new Posting(product.productId(), (float) weight));
            }
            norms.put(product.productId(), (float) Math.sqrt(norm));
        }
    }

    public List<ScoredDoc> search(String query, int topK) {
        Map<Integer, Float> queryTf = termFrequency(normalize(query));
        if (queryTf.isEmpty()) {
            return List.of();
        }
        Map<String, Float> scores = new HashMap<>();
        for (Map.Entry<Integer, Float> entry : queryTf.entrySet()) {
            List<Posting> list = postings.get(entry.getKey());
            if (list == null) {
                continue;
            }
            for (Posting posting : list) {
                scores.merge(posting.productId(), entry.getValue() * posting.weight(), Float::sum);
            }
        }
        double queryNorm = 0.0;
        for (float value : queryTf.values()) {
            queryNorm += value * value;
        }
        float queryLength = (float) Math.sqrt(queryNorm);

        PriorityQueue<ScoredDoc> heap = new PriorityQueue<>(
                Math.max(1, Math.min(topK, 512)),
                (left, right) -> Float.compare(left.score(), right.score())
        );
        for (Map.Entry<String, Float> entry : scores.entrySet()) {
            float norm = norms.getOrDefault(entry.getKey(), 1.0f);
            float cosine = queryLength == 0 || norm == 0 ? 0f : entry.getValue() / (queryLength * norm);
            if (cosine <= 0f) {
                continue;
            }
            heap.offer(new ScoredDoc(entry.getKey(), cosine));
            if (heap.size() > topK) {
                heap.poll();
            }
        }
        List<ScoredDoc> result = new ArrayList<>(heap);
        result.sort((left, right) -> Float.compare(right.score(), left.score()));
        return result;
    }

    public int size() {
        return productText.size();
    }

    public String locale() {
        return locale;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s\\p{Punct}]+", "");
    }

    private static Map<Integer, Float> termFrequency(String text) {
        Map<Integer, Float> tf = new HashMap<>();
        if (text == null || text.isBlank()) {
            return tf;
        }
        for (int n = MIN_N; n <= MAX_N; n++) {
            if (text.length() < n) {
                continue;
            }
            for (int i = 0; i + n <= text.length(); i++) {
                int hash = hash(text.substring(i, i + n));
                tf.merge(hash, 1.0f, Float::sum);
            }
        }
        for (Map.Entry<Integer, Float> entry : tf.entrySet()) {
            entry.setValue((float) (1.0 + Math.log(entry.getValue())));
        }
        return tf;
    }

    private static int hash(String value) {
        int hash = 0x811c9dc5;
        for (int i = 0; i < value.length(); i++) {
            hash ^= value.charAt(i);
            hash *= 0x01000193;
        }
        return hash & (DIMENSIONS - 1);
    }
}
