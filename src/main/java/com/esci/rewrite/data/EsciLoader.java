package com.esci.rewrite.data;

import com.esci.rewrite.model.EsciLabel;
import com.esci.rewrite.model.JudgedProduct;
import com.esci.rewrite.model.ProductDoc;
import com.esci.rewrite.model.QueryCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loader for the Amazon ESCI JSONL files.
 *
 * <p>Expected files (from the public ESCI distribution):
 * <ul>
 *   <li>{@code shopping_queries_dataset_examples.jsonl} — one row per judged pair</li>
 *   <li>{@code shopping_queries_dataset_products.jsonl} — product catalog</li>
 * </ul>
 */
public final class EsciLoader {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private EsciLoader() {
    }

    public static List<ProductDoc> loadProducts(Path path) throws IOException {
        if (!Files.exists(path)) {
            return List.of();
        }
        List<ProductDoc> products = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node = MAPPER.readTree(line);
                products.add(new ProductDoc(
                        text(node, "product_id"),
                        text(node, "product_locale"),
                        text(node, "product_title"),
                        text(node, "product_description"),
                        text(node, "product_brand"),
                        text(node, "product_color")
                ));
            }
        }
        return products;
    }

    public static List<QueryCase> loadQueries(Path path) throws IOException {
        if (!Files.exists(path)) {
            return List.of();
        }
        Map<String, QueryBuilder> builders = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode node = MAPPER.readTree(line);
                String queryId = text(node, "query_id");
                if (queryId.isEmpty()) {
                    continue;
                }
                QueryBuilder builder = builders.computeIfAbsent(queryId, id -> new QueryBuilder(
                        id,
                        text(node, "query"),
                        text(node, "query_locale"),
                        text(node, "split")
                ));
                builder.judged.add(new JudgedProduct(
                        text(node, "product_id"),
                        EsciLabel.from(text(node, "esci_label"))
                ));
            }
        }
        List<QueryCase> queries = new ArrayList<>(builders.size());
        for (QueryBuilder builder : builders.values()) {
            queries.add(builder.build());
        }
        return queries;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("");
    }

    private static final class QueryBuilder {
        private final String queryId;
        private final String query;
        private final String locale;
        private final String split;
        private final List<JudgedProduct> judged = new ArrayList<>();

        private QueryBuilder(String queryId, String query, String locale, String split) {
            this.queryId = queryId;
            this.query = query;
            this.locale = locale;
            this.split = split;
        }

        private QueryCase build() {
            return new QueryCase(queryId, query, locale, split, judged);
        }
    }
}
