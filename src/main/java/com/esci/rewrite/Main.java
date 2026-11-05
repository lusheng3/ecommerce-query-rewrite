package com.esci.rewrite;

import com.esci.rewrite.config.AppConfig;
import com.esci.rewrite.data.DataHealthCheck;
import com.esci.rewrite.data.EsciLoader;
import com.esci.rewrite.eval.ExperimentRunner;
import com.esci.rewrite.eval.QueryResult;
import com.esci.rewrite.index.Bm25Index;
import com.esci.rewrite.llm.LlmGateway;
import com.esci.rewrite.llm.LlmGateways;
import com.esci.rewrite.model.JudgedProduct;
import com.esci.rewrite.model.ProductDoc;
import com.esci.rewrite.model.QueryCase;
import com.esci.rewrite.model.QueryVariant;
import com.esci.rewrite.report.HumanCheckWriter;
import com.esci.rewrite.report.ReportWriter;
import com.esci.rewrite.experiment.VariantBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * CLI entry point.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("help") || args[0].equals("--help")) {
            printHelp();
            return;
        }

        switch (args[0]) {
            case "version" -> System.out.println("esci-query-rewrite 0.1.0");
            case "health" -> runHealth(args);
            case "smoke" -> runSmoke();
            case "build-variants" -> runBuildVariants(args);
            case "run-experiment" -> runExperiment(args);
            case "inspect-query" -> runInspectQuery(args);
            case "kappa" -> runKappa(args);
            default -> {
                System.err.println("Unknown command: " + args[0]);
                printHelp();
                System.exit(2);
            }
        }
    }

    private static void runHealth(String[] args) throws Exception {
        AppConfig config = AppConfig.defaults();
        Path examples = config.examplesPath();
        Path products = config.productsPath();
        Path out = config.reportsDir().resolve("data_health.md");

        for (int i = 1; i < args.length - 1; i++) {
            switch (args[i]) {
                case "--examples" -> examples = Path.of(args[++i]);
                case "--products" -> products = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                default -> {
                }
            }
        }

        requireData(examples, products);
        long started = System.currentTimeMillis();
        List<QueryCase> queries = EsciLoader.loadQueries(examples);
        List<ProductDoc> catalog = EsciLoader.loadProducts(products);

        String markdown = DataHealthCheck.buildReport(queries, catalog, Instant.now().toString());
        Files.createDirectories(out.getParent());
        Files.writeString(out, markdown, StandardCharsets.UTF_8);

        System.out.printf("Loaded %d queries (%d judgments) and %d products in %d ms%n",
                queries.size(),
                queries.stream().mapToInt(q -> q.judged().size()).sum(),
                catalog.size(),
                System.currentTimeMillis() - started);
        System.out.println("Wrote " + out.toAbsolutePath());
        System.out.println();
        System.out.print(summary(queries));
    }

    private static void runBuildVariants(String[] args) throws Exception {
        AppConfig config = AppConfig.defaults();
        Path examples = config.examplesPath();
        Path out = config.reportsDir().resolve("variants.jsonl");
        long seed = 42;

        for (int i = 1; i < args.length - 1; i++) {
            switch (args[i]) {
                case "--examples" -> examples = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                case "--seed" -> seed = Long.parseLong(args[++i]);
                default -> {
                }
            }
        }

        if (!Files.exists(examples)) {
            requireData(examples, config.productsPath());
        }
        List<QueryCase> queries = EsciLoader.loadQueries(examples);
        VariantBuilder builder = new VariantBuilder(seed);
        List<QueryVariant> variants = builder.build(queries);

        Files.createDirectories(out.getParent());
        StringBuilder jsonl = new StringBuilder();
        for (QueryVariant variant : variants) {
            jsonl.append(String.format(Locale.ROOT,
                    "{\"variant_id\":\"%s\",\"source_query_id\":\"%s\",\"group\":\"%s\","
                            + "\"defect\":\"%s\",\"locale\":\"%s\",\"query\":\"%s\",\"judged\":%d}%n",
                    escape(variant.variantId()), escape(variant.sourceQueryId()),
                    escape(variant.group()), escape(variant.defectType()),
                    escape(variant.locale()), escape(variant.text()), variant.judged().size()));
        }
        Files.writeString(out, jsonl.toString(), StandardCharsets.UTF_8);

        Map<String, Map<String, Long>> counts = new TreeMap<>();
        for (QueryVariant variant : variants) {
            counts.computeIfAbsent(variant.group(), key -> new TreeMap<>())
                    .merge(variant.defectType(), 1L, Long::sum);
        }
        System.out.println("Built " + variants.size() + " variants");
        counts.forEach((group, defects) -> System.out.println("  " + group + " " + defects));
        builder.warnings().forEach(System.out::println);
        System.out.println("Wrote " + out.toAbsolutePath());
    }

    private static void runExperiment(String[] args) throws Exception {
        AppConfig config = AppConfig.defaults();
        Path examples = config.examplesPath();
        Path products = config.productsPath();
        Path out = config.reportsDir();
        long seed = 42;
        int limitPerGroup = Integer.MAX_VALUE;
        List<String> groups = List.of("us", "es", "jp", "code_switch");

        for (int i = 1; i < args.length - 1; i++) {
            switch (args[i]) {
                case "--examples" -> examples = Path.of(args[++i]);
                case "--products" -> products = Path.of(args[++i]);
                case "--out" -> out = Path.of(args[++i]);
                case "--seed" -> seed = Long.parseLong(args[++i]);
                case "--limit" -> limitPerGroup = Integer.parseInt(args[++i]);
                case "--groups" -> groups = List.of(args[++i].split(","));
                default -> {
                }
            }
        }

        requireData(examples, products);
        long started = System.currentTimeMillis();
        System.out.println("Loading data...");
        List<QueryCase> queries = EsciLoader.loadQueries(examples);
        List<ProductDoc> catalog = EsciLoader.loadProducts(products);
        System.out.printf("  %d queries, %d judgments, %d products%n",
                queries.size(), queries.stream().mapToInt(q -> q.judged().size()).sum(), catalog.size());

        VariantBuilder builder = new VariantBuilder(seed);
        final List<String> selectedGroups = List.copyOf(groups);
        final int perGroupLimit = limitPerGroup;
        List<QueryVariant> variants = new ArrayList<>(builder.build(queries).stream()
                .filter(variant -> selectedGroups.contains(variant.group()))
                .toList());

        if (limitPerGroup != Integer.MAX_VALUE) {
            Map<String, Integer> seen = new LinkedHashMap<>();
            variants = variants.stream().filter(variant -> {
                int count = seen.merge(variant.group(), 1, Integer::sum);
                return count <= perGroupLimit;
            }).toList();
        }

        System.out.println("Variants: " + variants.size());
        LlmGateway gateway = LlmGateways.fromEnv();
        System.out.println("Backend: " + gateway.name());

        List<QueryResult> results;
        try (ExperimentRunner runner = new ExperimentRunner(catalog, gateway)) {
            for (Map.Entry<String, ExperimentRunner.LocaleIndex> entry : runner.indexes().entrySet()) {
                System.out.printf("  index %s: %d products, %d vocab terms%n",
                        entry.getKey(), entry.getValue().store().size(),
                        entry.getValue().vocabulary().size());
            }
            System.out.println("Running matrix...");
            results = runner.run(variants);
        }

        Files.createDirectories(out);
        ReportWriter.write(out, results,
                new ReportWriter.Metadata(gateway.name(), builder.warnings(),
                        Instant.now().toString(), variants.size()));
        HumanCheckWriter.write(out.resolve("human_check.csv"), results, seed);

        System.out.printf("Wrote %d result rows in %d ms%n",
                results.size(), System.currentTimeMillis() - started);
        System.out.println("  " + out.resolve("REPORT.md").toAbsolutePath());
        System.out.println("  " + out.resolve("aggregate.csv").toAbsolutePath());
        System.out.println("  " + out.resolve("experiment_results.csv").toAbsolutePath());
        System.out.println("  " + out.resolve("human_check.csv").toAbsolutePath());
        printAggregate(out.resolve("aggregate.csv"));
    }

    private static void runInspectQuery(String[] args) throws Exception {
        AppConfig config = AppConfig.defaults();
        Path products = config.productsPath();
        String query = null;
        String locale = "us";
        String defect = "clean";

        for (int i = 1; i < args.length - 1; i++) {
            switch (args[i]) {
                case "--query" -> query = args[++i];
                case "--locale" -> locale = args[++i];
                case "--defect" -> defect = args[++i];
                case "--products" -> products = Path.of(args[++i]);
                default -> {
                }
            }
        }
        if (query == null || query.isBlank()) {
            System.err.println("inspect-query requires --query \"...\"");
            System.exit(2);
        }
        if (!Files.exists(products)) {
            requireData(config.examplesPath(), products);
        }

        List<ProductDoc> catalog = EsciLoader.loadProducts(products);
        LlmGateway gateway = LlmGateways.fromEnv();
        QueryVariant variant = new QueryVariant("inspect", "inspect", query, locale,
                "code_switch".equalsIgnoreCase(locale) ? "code_switch" : locale, defect, List.of());
        Map<String, JudgedProduct> ignored = Map.of();

        try (ExperimentRunner runner = new ExperimentRunner(catalog, gateway)) {
            List<QueryResult> results = runner.run(List.of(variant));
            System.out.println("Backend: " + gateway.name());
            System.out.println("Query:   " + query);
            System.out.println("Locale:  " + locale + "   Defect: " + defect);
            System.out.println();
            for (QueryResult row : results) {
                System.out.printf("[%s] level=%s cpr=%.2f entailment=%.2f%n",
                        row.method(), row.level(), row.cpr(), row.entailment());
                System.out.println("  rewrite: " + row.rewrittenQuery());
                if (!row.failures().isBlank()) {
                    System.out.println("  gate:    " + row.failures());
                }
                System.out.println("  top10:   " + String.join(", ", row.productIds()));
                System.out.println();
            }
            ignored.size();
        }
    }

    private static void runKappa(String[] args) throws Exception {
        Path file = null;
        for (int i = 1; i < args.length - 1; i++) {
            if (args[i].equals("--file")) {
                file = Path.of(args[++i]);
            }
        }
        if (file == null || !Files.exists(file)) {
            System.err.println("kappa requires --file <annotated.csv> with columns label_a,label_b");
            System.exit(2);
        }
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty()) {
            System.err.println("empty file");
            return;
        }
        List<String> header = parseCsvLine(lines.get(0));
        int aIndex = header.indexOf("label_a");
        int bIndex = header.indexOf("label_b");
        if (aIndex < 0 || bIndex < 0) {
            System.err.println("header must contain label_a and label_b");
            return;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        int n = 0;
        long agreements = 0;
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).isBlank()) {
                continue;
            }
            List<String> row = parseCsvLine(lines.get(i));
            if (row.size() <= Math.max(aIndex, bIndex)) {
                continue;
            }
            String a = row.get(aIndex).trim();
            String b = row.get(bIndex).trim();
            if (a.isEmpty() || b.isEmpty()) {
                continue;
            }
            n++;
            if (a.equals(b)) {
                agreements++;
            }
            counts.merge(a, 1, Integer::sum);
            counts.merge(b, 1, Integer::sum);
        }
        if (n == 0) {
            System.out.println("No annotated rows found.");
            return;
        }
        double po = (double) agreements / n;
        final int items = n;
        double pe = counts.values().stream()
                .mapToDouble(count -> Math.pow(count / (2.0 * items), 2))
                .sum();
        double kappa = pe >= 1.0 ? 0.0 : (po - pe) / (1.0 - pe);
        System.out.printf(Locale.ROOT, "Items: %d  agreement: %.3f  expected: %.3f  Cohen's kappa: %.3f%n",
                n, po, pe, kappa);
    }

    private static void printAggregate(Path path) throws Exception {
        if (!Files.exists(path)) {
            return;
        }
        List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        System.out.println();
        System.out.println("Aggregate (RecallE@10):");
        for (String line : lines) {
            if (line.startsWith("method,")) {
                continue;
            }
            String[] parts = line.split(",");
            if (parts.length >= 8) {
                System.out.printf("  %-3s %-12s %s [%s, %s]%n",
                        parts[0], parts[1], parts[6], parts[7], parts[8]);
            }
        }
    }

    private static String summary(List<QueryCase> queries) {
        StringBuilder builder = new StringBuilder("Per-locale query counts:\n");
        Map<String, Long> byLocale = queries.stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        q -> q.locale().isBlank() ? "unknown" : q.locale(),
                        java.util.TreeMap::new,
                        java.util.stream.Collectors.counting()));
        byLocale.forEach((locale, count) ->
                builder.append(String.format("  %-12s %d%n", locale, count)));
        return builder.toString();
    }

    private static void runSmoke() throws Exception {
        List<ProductDoc> demo = List.of(
                new ProductDoc("p1", "us", "Decathlon Men's Waterproof Hiking Jacket", "windproof rain coat", "Decathlon", "blue"),
                new ProductDoc("p2", "us", "Generic Men's Rain Jacket", "water resistant shell", "Generic", "black"),
                new ProductDoc("p3", "us", "Apple iPhone 15 Silicone Case", "protective phone cover", "Apple", "clear")
        );

        try (Bm25Index index = new Bm25Index("us")) {
            index.addAll(demo);
            index.commit();
            System.out.println("Indexed " + index.size() + " demo documents");
            System.out.println();
            System.out.println("Query: decathlon waterproof jacket");
            for (Bm25Index.ScoredDoc hit : index.search("decathlon waterproof jacket", 3)) {
                System.out.printf("  %.4f  %s%n", hit.score(), hit.productId());
            }
        }

        try (Bm25Index index = new Bm25Index("jp")) {
            index.addAll(List.of(
                    new ProductDoc("j1", "jp", "デカトロン メンズ 防水 ジャケット", "アウトドア レインコート", "デカトロン", "青"),
                    new ProductDoc("j2", "jp", "防水 登山 ウェア", "レインウェア", "ノーブランド", "黒")));
            index.commit();
            System.out.println();
            System.out.println("Japanese analyzer check: 防水 ジャケット");
            for (Bm25Index.ScoredDoc hit : index.search("防水 ジャケット", 2)) {
                System.out.printf("  %.4f  %s%n", hit.score(), hit.productId());
            }
        }
    }

    private static void requireData(Path examples, Path products) {
        if (!Files.exists(examples) || !Files.exists(products)) {
            System.err.println("Missing dataset files:");
            System.err.println("  " + examples.toAbsolutePath());
            System.err.println("  " + products.toAbsolutePath());
            System.err.println();
            System.err.println("Run the sampler first:");
            System.err.println("  python tools/build_dataset.py --arrow-dir data/raw/arrow --out-dir data/raw");
            System.exit(1);
        }
    }

    private static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (ch == ',' && !quoted) {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void printHelp() {
        System.out.println("""
                ESCI Query Rewrite Lab

                Usage:
                  java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar <command> [options]

                Commands:
                  health           Audit the ESCI sample and write reports/data_health.md
                  build-variants   Build and dump the stratified query variants
                  run-experiment   Run M0-M3 across us/es/jp/code_switch
                  inspect-query    Show rewrite, gate result, and top-10 for one query
                  kappa            Compute Cohen's kappa from two annotation columns
                  smoke            Verify Lucene BM25 and locale analyzers (no dataset)
                  version          Print version
                  help             Print this message

                Common options:
                  --examples <path>   judgments jsonl
                  --products <path>   product catalog jsonl
                  --out <path>        output directory or file
                  --seed <n>          deterministic seed (default 42)

                run-experiment extra options:
                  --groups us,es,jp,code_switch
                  --limit <n>         keep at most n variants per group (smoke runs)

                Environment:
                  DASHSCOPE_API_KEY / OPENAI_API_KEY / LLM_API_KEY  remote backend
                  LLM_BASE_URL, LLM_MODEL                            remote endpoint and model
                  JEV_API_KEY, JEV_BASE_URL                          TypeSafe decision endpoint
                """);
    }
}
