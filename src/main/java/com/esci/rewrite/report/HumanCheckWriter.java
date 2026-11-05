package com.esci.rewrite.report;

import com.esci.rewrite.eval.QueryResult;
import com.esci.rewrite.rewrite.IntentConstraints;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Exports the 120-item human fidelity sheet.
 *
 * <p>Each item asks one question: does the rewrite preserve the shopping intent
 * and its hard constraints? Two annotators can fill `label_a` / `label_b` with
 * 1 (preserved) or 0 (drifted). `kappa` then computes Cohen's kappa.
 */
public final class HumanCheckWriter {

    public static final int ITEMS = 120;
    public static final int PER_METHOD = 40;

    private HumanCheckWriter() {
    }

    public static void write(Path path, List<QueryResult> results, long seed) throws IOException {
        Map<String, List<QueryResult>> byMethod = new LinkedHashMap<>();
        for (String method : List.of("M1", "M2", "M3")) {
            byMethod.put(method, new ArrayList<>());
        }
        for (QueryResult row : results) {
            if (byMethod.containsKey(row.method())) {
                byMethod.get(row.method()).add(row);
            }
        }

        Random random = new Random(seed);
        List<QueryResult> sample = new ArrayList<>();
        for (Map.Entry<String, List<QueryResult>> entry : byMethod.entrySet()) {
            List<QueryResult> pool = new ArrayList<>(entry.getValue());
            Collections.shuffle(pool, random);
            sample.addAll(pool.stream().limit(PER_METHOD).toList());
        }

        StringBuilder csv = new StringBuilder();
        csv.append("item_id,group,defect,method,original,rewritten,intended_constraints,")
                .append("auto_constraint_preserved,label_a,label_b,notes\n");
        int index = 1;
        for (QueryResult row : sample) {
            IntentConstraints.Extracted intended = IntentConstraints.extract(row.originalQuery());
            csv.append(index++).append(',')
                    .append(csv(row.group())).append(',')
                    .append(csv(row.defect())).append(',')
                    .append(csv(row.method())).append(',')
                    .append(csv(row.originalQuery())).append(',')
                    .append(csv(row.rewrittenQuery())).append(',')
                    .append(csv(String.join(" | ", intended.hard()))).append(',')
                    .append(row.cpr() >= 0.999 ? 1 : 0).append(',')
                    .append(',').append(',').append('\n');
        }
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static String csv(String value) {
        String text = value == null ? "" : value;
        if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
