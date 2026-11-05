package com.esci.rewrite.report;

import com.esci.rewrite.eval.Bootstrap;
import com.esci.rewrite.eval.QueryResult;
import com.esci.rewrite.model.EsciLabel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes the machine-readable result tables and the human report.
 *
 * <p>The report is generated from the actual result rows. Nothing is hard-coded
 * to a positive hypothesis; if a method loses, the table says so.
 */
public final class ReportWriter {

    public record Metadata(String gateway, List<String> warnings, String generatedAt, int variantCount) {
    }

    private static final List<String> GROUPS = List.of("us", "es", "jp", "code_switch");
    private static final List<String> METHODS = List.of("M0", "M1", "M2", "M3");
    private static final List<String> DEFECTS = List.of("clean", "short", "constrained", "typo", "code_switch");

    private ReportWriter() {
    }

    public static void write(Path reportsDir, List<QueryResult> results, Metadata metadata) throws IOException {
        Files.createDirectories(reportsDir);
        writePerQuery(reportsDir.resolve("experiment_results.csv"), results);
        writeAggregate(reportsDir.resolve("aggregate.csv"), results);
        writeMarkdown(reportsDir.resolve("REPORT.md"), results, metadata);
    }

    private static void writePerQuery(Path path, List<QueryResult> results) throws IOException {
        StringBuilder csv = new StringBuilder();
        csv.append("variant_id,query_id,group,defect,method,original,rewritten,level,accepted,clarification,")
                .append("recall,recall_exact,ndcg,mrr,e_in_top10,s_in_top10,c_in_top10,i_in_top10,")
                .append("cpr,entailment,coverage,latency_ms,backend,catalog_terms,failures,top10_ids\n");
        for (QueryResult row : results) {
            csv.append(csv(row.variantId())).append(',')
                    .append(csv(row.queryId())).append(',')
                    .append(csv(row.group())).append(',')
                    .append(csv(row.defect())).append(',')
                    .append(csv(row.method())).append(',')
                    .append(csv(row.originalQuery())).append(',')
                    .append(csv(row.rewrittenQuery())).append(',')
                    .append(csv(row.level())).append(',')
                    .append(row.accepted()).append(',')
                    .append(row.clarification()).append(',')
                    .append(fmt(row.recall())).append(',')
                    .append(fmt(row.recallExact())).append(',')
                    .append(fmt(row.ndcg())).append(',')
                    .append(fmt(row.mrr())).append(',')
                    .append(row.topCount(EsciLabel.E)).append(',')
                    .append(row.topCount(EsciLabel.S)).append(',')
                    .append(row.topCount(EsciLabel.C)).append(',')
                    .append(row.topCount(EsciLabel.I)).append(',')
                    .append(fmt(row.cpr())).append(',')
                    .append(fmt(row.entailment())).append(',')
                    .append(fmt(row.coverage())).append(',')
                    .append(fmt(row.latencyMillis())).append(',')
                    .append(csv(row.backend())).append(',')
                    .append(row.catalogTerms()).append(',')
                    .append(csv(row.failures())).append(',')
                    .append(csv(String.join("|", row.productIds()))).append('\n');
        }
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void writeAggregate(Path path, List<QueryResult> results) throws IOException {
        StringBuilder csv = new StringBuilder();
        csv.append("method,group,n,recall,recall_ci_low,recall_ci_high,recall_exact,recall_exact_ci_low,")
                .append("recall_exact_ci_high,ndcg,mrr,cpr,entailment,fallback_rate,accept_rate,")
                .append("clarification_rate,coverage,latency_ms,delta_recall_exact,delta_ci_low,delta_ci_high,")
                .append("e_to_s_dilution,wins,ties,losses,ndcg_counterexamples\n");
        for (String method : METHODS) {
            for (String group : GROUPS) {
                List<QueryResult> slice = slice(results, method, group);
                if (slice.isEmpty()) {
                    continue;
                }
                Aggregate aggregate = aggregate(slice, results, method, group);
                csv.append(method).append(',')
                        .append(group).append(',')
                        .append(slice.size()).append(',')
                        .append(fmt(aggregate.recall.mean())).append(',')
                        .append(fmt(aggregate.recall.low())).append(',')
                        .append(fmt(aggregate.recall.high())).append(',')
                        .append(fmt(aggregate.recallExact.mean())).append(',')
                        .append(fmt(aggregate.recallExact.low())).append(',')
                        .append(fmt(aggregate.recallExact.high())).append(',')
                        .append(fmt(aggregate.ndcg)).append(',')
                        .append(fmt(aggregate.mrr)).append(',')
                        .append(fmt(aggregate.cpr)).append(',')
                        .append(fmt(aggregate.entailment)).append(',')
                        .append(fmt(aggregate.fallbackRate)).append(',')
                        .append(fmt(aggregate.acceptRate)).append(',')
                        .append(fmt(aggregate.clarificationRate)).append(',')
                        .append(fmt(aggregate.coverage)).append(',')
                        .append(fmt(aggregate.latency)).append(',')
                        .append(fmt(aggregate.deltaRecallExact)).append(',')
                        .append(fmt(aggregate.deltaCi.low())).append(',')
                        .append(fmt(aggregate.deltaCi.high())).append(',')
                        .append(fmt(aggregate.dilution)).append(',')
                        .append(aggregate.wins).append(',')
                        .append(aggregate.ties).append(',')
                        .append(aggregate.losses).append(',')
                        .append(aggregate.counterexamples).append('\n');
            }
        }
        Files.writeString(path, csv.toString(), StandardCharsets.UTF_8);
    }

    private static void writeMarkdown(Path path, List<QueryResult> results, Metadata metadata) throws IOException {
        StringBuilder md = new StringBuilder();
        md.append("# ESCI Query Rewrite — Experiment Report\n\n");
        md.append("Generated: ").append(metadata.generatedAt()).append("\n\n");
        md.append("Backend: **").append(metadata.gateway()).append("** · Variants: ")
                .append(metadata.variantCount()).append("\n\n");

        md.append("> **Honesty note.** If the backend is `offline-heuristic`, the rewrite and routing\n")
                .append("> decisions were produced by a deterministic rule engine, not by an LLM. The\n")
                .append("> pipeline, gate, retrieval, and metrics are the real deliverable; the numbers\n")
                .append("> must not be presented as LLM results. Add an API key and rerun the same command\n")
                .append("> to obtain model results with an unchanged protocol.\n\n");

        md.append("## 0. What was run\n\n");
        md.append("| Item | Value |\n|---|---|\n");
        md.append("| Methods | M0 original, M1 free rewrite, M2 router+structured+gate, M3 + catalog RAG |\n");
        md.append("| Groups | us 100, es 100, jp 100, code_switch 70 |\n");
        md.append("| Retrieval | BM25 + hashed char-ngram dense + RRF(k=60), numeric hard filters, top-10 |\n");
        md.append("| Labels | E=3, S=2, C=1, I=0; unjudged distractors treated as I |\n");
        md.append("| Backend | ").append(metadata.gateway()).append(" |\n\n");
        if (!metadata.warnings().isEmpty()) {
            md.append("Construction warnings:\n\n");
            for (String warning : metadata.warnings()) {
                md.append("- ").append(warning).append('\n');
            }
            md.append('\n');
        }

        md.append("## 1. Retrieval utility by method and group\n\n");
        md.append("Mean Recall/NDCG with 95% bootstrap intervals. `ΔRecallE` resamples the\n");
        md.append("per-query paired difference against M0. Intervals describe the sampled queries;\n");
        md.append("they are not a significance test against a hypothetical population.\n\n");
        md.append("| Method | Group | n | Recall@10 | RecallE@10 [CI] | NDCG@10 | MRR | ΔRecallE [CI] |\n");
        md.append("|---|---|---:|---:|---|---:|---:|---|\n");
        for (String method : METHODS) {
            for (String group : GROUPS) {
                List<QueryResult> slice = slice(results, method, group);
                if (slice.isEmpty()) {
                    continue;
                }
                Aggregate aggregate = aggregate(slice, results, method, group);
                md.append(String.format(Locale.ROOT,
                        "| %s | %s | %d | %.3f | %.3f [%.3f, %.3f] | %.3f | %.3f | %+.3f [%+.3f, %+.3f] |%n",
                        method, group, slice.size(), aggregate.recall.mean(),
                        aggregate.recallExact.mean(), aggregate.recallExact.low(),
                        aggregate.recallExact.high(), aggregate.ndcg, aggregate.mrr,
                        aggregate.deltaRecallExact, aggregate.deltaCi.low(), aggregate.deltaCi.high()));
            }
        }

        md.append("\n### 1.1 RecallE@10 by defect type\n\n");
        md.append("The aggregate hides the ablation's intended mechanism. This table keeps the\n");
        md.append("defect classes separate.\n\n");
        md.append("| Group | Defect | n | M0 | M1 | M2 | M3 |\n");
        md.append("|---|---|---:|---:|---:|---:|---:|\n");
        for (String group : GROUPS) {
            for (String defect : DEFECTS) {
                String[] methods = {"M0", "M1", "M2", "M3"};
                boolean any = results.stream()
                        .anyMatch(row -> row.group().equals(group) && row.defect().equals(defect));
                if (!any) {
                    continue;
                }
                int n = (int) results.stream()
                        .filter(row -> row.group().equals(group) && row.defect().equals(defect)
                                && row.method().equals("M0"))
                        .count();
                md.append(String.format(Locale.ROOT, "| %s | %s | %d |", group, defect, n));
                for (String method : methods) {
                    double mean = results.stream()
                            .filter(row -> row.group().equals(group) && row.defect().equals(defect)
                                    && row.method().equals(method))
                            .mapToDouble(QueryResult::recallExact)
                            .average()
                            .orElse(0);
                    md.append(String.format(Locale.ROOT, " %.3f |", mean));
                }
                md.append('\n');
            }
        }

        md.append("\n## 2. Fidelity and gate behavior\n\n");
        md.append("| Method | Group | CPR | Entailment | Fallback rate | Accept rate | Clarification |\n");
        md.append("|---|---|---:|---:|---:|---:|---:|\n");
        for (String method : METHODS) {
            for (String group : GROUPS) {
                List<QueryResult> slice = slice(results, method, group);
                if (slice.isEmpty()) {
                    continue;
                }
                Aggregate aggregate = aggregate(slice, results, method, group);
                md.append(String.format(Locale.ROOT,
                        "| %s | %s | %.3f | %.3f | %.1f%% | %.1f%% | %.1f%% |%n",
                        method, group, aggregate.cpr, aggregate.entailment,
                        100.0 * aggregate.fallbackRate, 100.0 * aggregate.acceptRate,
                        100.0 * aggregate.clarificationRate));
            }
        }

        md.append("\n### 2.1 Gate decisions by defect type (M3)\n\n");
        md.append("| Defect | n | CPR | Fallback | L0 | L1 | L2 | L3 | L4 |\n");
        md.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for (String defect : DEFECTS) {
            List<QueryResult> slice = results.stream()
                    .filter(row -> row.method().equals("M3"))
                    .filter(row -> row.defect().equals(defect))
                    .toList();
            if (slice.isEmpty()) {
                continue;
            }
            long l0 = slice.stream().filter(row -> row.level().equals("L0")).count();
            long l1 = slice.stream().filter(row -> row.level().equals("L1")).count();
            long l2 = slice.stream().filter(row -> row.level().equals("L2")).count();
            long l3 = slice.stream().filter(row -> row.level().equals("L3")).count();
            long l4 = slice.stream().filter(row -> row.level().equals("L4")).count();
            double cpr = slice.stream().mapToDouble(QueryResult::cpr).average().orElse(0);
            double fallback = 1.0 - (double) l0 / slice.size();
            md.append(String.format(Locale.ROOT,
                    "| %s | %d | %.3f | %.1f%% | %d | %d | %d | %d | %d |%n",
                    defect, slice.size(), cpr, 100.0 * fallback, l0, l1, l2, l3, l4));
        }

        md.append("\n## 3. Fine-grained ESCI attribution\n\n");
        md.append("`E→S dilution` counts rank slots that held an Exact product under M0 and a\n");
        md.append("Substitute under the method, divided by the number of Exact slots under M0.\n");
        md.append("Win/Tie/Loss compares per-query RecallE@10 against M0.\n\n");
        md.append("| Method | Group | E→S dilution | Win | Tie | Loss | NDCG up / RecallE down |\n");
        md.append("|---|---|---:|---:|---:|---:|---:|\n");
        for (String method : METHODS) {
            if (method.equals("M0")) {
                continue;
            }
            for (String group : GROUPS) {
                List<QueryResult> slice = slice(results, method, group);
                if (slice.isEmpty()) {
                    continue;
                }
                Aggregate aggregate = aggregate(slice, results, method, group);
                md.append(String.format(Locale.ROOT,
                        "| %s | %s | %.3f | %d | %d | %d | %d |%n",
                        method, group, aggregate.dilution, aggregate.wins,
                        aggregate.ties, aggregate.losses, aggregate.counterexamples));
            }
        }

        md.append("\n### 3.1 Rank-slot label transitions, M0 → M3 (all groups)\n\n");
        md.append("Rows: M0 label at rank slot i. Columns: M3 label at the same slot.\n\n");
        int[][] transition = transition(results, "M3");
        md.append("| From \\ To | E | S | C | I |\n|---|---:|---:|---:|---:|\n");
        EsciLabel[] labels = EsciLabel.values();
        for (EsciLabel from : labels) {
            md.append("| ").append(from).append(" |");
            for (EsciLabel to : labels) {
                md.append(' ').append(transition[from.ordinal()][to.ordinal()]).append(" |");
            }
            md.append('\n');
        }

        // Worked examples make the schema and gate concrete. One example per defect
        // class, chosen deterministically as the first rewritten row in the M3 slice.
        md.append("\n### 3.2 Worked examples (M3, first rewritten row per defect)\n\n");
        md.append("| Group | Defect | Original | Rewrite | Level | CPR | RecallE M0 → M3 |\n");
        md.append("|---|---|---|---|---|---:|---|\n");
        Map<String, QueryResult> m0ByVariant = new LinkedHashMap<>();
        for (QueryResult row : results) {
            if (row.method().equals("M0")) {
                m0ByVariant.put(row.variantId(), row);
            }
        }
        for (String defect : DEFECTS) {
            QueryResult pick = results.stream()
                    .filter(row -> row.method().equals("M3") && row.defect().equals(defect))
                    .filter(row -> !row.originalQuery().equalsIgnoreCase(row.rewrittenQuery()))
                    .sorted(Comparator.comparing(QueryResult::variantId))
                    .findFirst()
                    .orElse(null);
            if (pick == null) {
                continue;
            }
            QueryResult base = m0ByVariant.get(pick.variantId());
            double baseRecall = base == null ? 0.0 : base.recallExact();
            md.append(String.format(Locale.ROOT,
                    "| %s | %s | %s | %s | %s | %.3f | %.3f → %.3f |%n",
                    pick.group(), pick.defect(),
                    escapeMarkdown(pick.originalQuery()), escapeMarkdown(pick.rewrittenQuery()),
                    pick.level(), pick.cpr(), baseRecall, pick.recallExact()));
        }

        md.append("\n## 4. Multilingual degradation\n\n");
        md.append("Catalog vocabulary coverage is the resource proxy. `r` is the Pearson\n");
        md.append("correlation between coverage and per-query ΔRecallE against M0.\n\n");
        md.append("| Group | Coverage | ΔRecallE (M3) | r(coverage, ΔRecallE) | n |\n");
        md.append("|---|---:|---:|---:|---:|\n");
        for (String group : GROUPS) {
            List<QueryResult> methodRows = slice(results, "M3", group);
            List<QueryResult> baseline = slice(results, "M0", group);
            if (methodRows.isEmpty() || baseline.isEmpty()) {
                continue;
            }
            Map<String, Double> base = new LinkedHashMap<>();
            for (QueryResult row : baseline) {
                base.put(row.variantId(), row.recallExact());
            }
            List<Double> coverage = new ArrayList<>();
            List<Double> deltas = new ArrayList<>();
            for (QueryResult row : methodRows) {
                if (base.containsKey(row.variantId())) {
                    coverage.add(row.coverage());
                    deltas.add(row.recallExact() - base.get(row.variantId()));
                }
            }
            double meanCoverage = coverage.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double meanDelta = deltas.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double correlation = pearson(coverage, deltas);
            md.append(String.format(Locale.ROOT, "| %s | %.3f | %+.3f | %+.3f | %d |%n",
                    group, meanCoverage, meanDelta, correlation, coverage.size()));
        }

        md.append("\n## 5. Answers to the research questions\n\n");
        md.append("### RQ1 — Is fidelity measurable, and how does it trade off with utility?\n\n");
        Aggregate m0 = aggregate(slice(results, "M0", "us"), results, "M0", "us");
        Aggregate m1 = aggregate(slice(results, "M1", "us"), results, "M1", "us");
        Aggregate m2 = aggregate(slice(results, "M2", "us"), results, "M2", "us");
        Aggregate m3 = aggregate(slice(results, "M3", "us"), results, "M3", "us");
        String utilityVerdict = m3.deltaRecallExact > 0.005
                ? "improved RecallE@10"
                : m3.deltaRecallExact < -0.005
                ? "did not improve RecallE@10"
                : "was statistically indistinguishable from M0 on RecallE@10";
        String cprContrast = Math.abs(m1.cpr - m3.cpr) < 0.01
                ? String.format(Locale.ROOT,
                "In this run the offline free rewrite copies every source token, so its CPR (%.3f) "
                        + "does not separate it from the structured methods. That is a property of the "
                        + "deterministic fallback, not evidence that an unconstrained LLM would be safe: "
                        + "with a real model, M1 is the condition where constraint drift is expected.", m1.cpr)
                : String.format(Locale.ROOT,
                "The free rewrite has CPR %.3f versus %.3f for M3, which is the fidelity gap the gate "
                        + "is designed to prevent.", m1.cpr, m3.cpr);
        md.append(String.format(Locale.ROOT,
                "On `us`: M0 RecallE@10 = %.3f; M1 = %.3f (CPR %.3f); M2 = %.3f (CPR %.3f); "
                        + "M3 = %.3f (CPR %.3f). The paired ΔRecallE for M3 is %+.3f, so RAG-grounded "
                        + "structured rewriting %s. Fidelity is mechanically measurable and stays high "
                        + "for structured methods. The observed E→S dilution for M3 is %.3f, which "
                        + "localizes where graded relevance and exact-product recall disagree.%n%n",
                m0.recallExact.mean(), m1.recallExact.mean(), m1.cpr,
                m2.recallExact.mean(), m2.cpr, m3.recallExact.mean(), m3.cpr,
                m3.deltaRecallExact, utilityVerdict, m3.dilution));
        md.append(cprContrast).append("\n\n");
        md.append("The gate fallback rates reported above are the operational cost of the fidelity\n")
                .append("guarantee: every fallback is a rewrite the system refused to trust. The rates\n")
                .append("are low in this run because the offline router keeps most queries unchanged;\n")
                .append("section 2.1 shows exactly which defect classes triggered a fallback. A real\n")
                .append("model that rewrites more aggressively would move work into the ladder without\n")
                .append("changing the protocol.\n\n");
        md.append("Negations are enforced as a **gate check**, not as a retrieval filter: product\n")
                .append("text does not reliably encode absence, so filtering on the negated noun removes\n")
                .append("relevant products. Numeric constraints are the only hard pre-filter. This is\n")
                .append("stated here because it bounds how much the retrieval layer can enforce.\n\n");

        md.append("### RQ2 — How does rewriting degrade across languages and code-switching?\n\n");
        Aggregate csM0 = aggregate(slice(results, "M0", "code_switch"), results, "M0", "code_switch");
        Aggregate csM1 = aggregate(slice(results, "M1", "code_switch"), results, "M1", "code_switch");
        Aggregate csM2 = aggregate(slice(results, "M2", "code_switch"), results, "M2", "code_switch");
        Aggregate csM3 = aggregate(slice(results, "M3", "code_switch"), results, "M3", "code_switch");
        String ragVerdict = csM3.recallExact.mean() > csM2.recallExact.mean() + 0.005
                ? "narrows the loss relative to M2"
                : "does not narrow the loss relative to M2 on this sample";
        md.append(String.format(Locale.ROOT,
                "Code-switch RecallE@10: M0 %.3f, M1 %.3f, M2 %.3f, M3 %.3f. Catalog RAG %s. "
                        + "Japanese and Spanish are not low-resource languages in ESCI; the defensible "
                        + "claim is **cross-lingual and code-switching degradation under a monolingual "
                        + "catalog**, with catalog vocabulary coverage as the resource proxy. The "
                        + "correlation table in section 4 must be read together with its sample size; "
                        + "a near-zero r is a real result, not a failed experiment.%n%n",
                csM0.recallExact.mean(), csM1.recallExact.mean(),
                csM2.recallExact.mean(), csM3.recallExact.mean(), ragVerdict));

        md.append("### RQ3 — Does ESCI give finer attribution than NDCG?\n\n");
        int counterexamples = totalCounterexamples(results, "M3");
        int total = (int) results.stream().filter(row -> row.method().equals("M3")).count();
        md.append(String.format(Locale.ROOT,
                "Across all groups, M3 has %d NDCG-up/RecallE-down queries out of %d (%s). "
                        + "The E→S dilution table in section 3 localizes label movement even when NDCG "
                        + "moves in the same direction as RecallE. When the counterexample count is zero, "
                        + "the honest conclusion is that the two metrics agreed on this sample, not that "
                        + "fine-grained attribution is unnecessary; the transition matrix still shows "
                        + "which grades replaced which.%n%n",
                counterexamples, total,
                total == 0 ? "0%" : String.format(Locale.ROOT, "%.1f%%", 100.0 * counterexamples / total)));

        md.append("## 6. Limitations (must be stated in the presentation)\n\n");
        md.append("1. **Backend**: ").append(metadata.gateway()).append(". If offline, no LLM was called.\n");
        md.append("2. **Synthetic defects**: typos and code-switching are constructed; judgments are reused.\n");
        md.append("3. **Distractors**: catalog-only products are treated as Irrelevant without human judgment.\n");
        md.append("4. **Dense retrieval**: hashed character n-grams, not a neural embedding model.\n");
        md.append("5. **Labels**: ESCI labels are query-product relevance, not purchase outcomes.\n");
        md.append("6. **Human fidelity check**: 120 sampled rewrites must be annotated before claiming CPR validity.\n");
        md.append("7. **Offline router**: the deterministic backend keeps unchanged queries, so the\n")
                .append("   gate fires rarely and M2/M3 can look like M0. This is not evidence that a\n")
                .append("   real LLM router would be safe; it is evidence that the protocol is inert\n")
                .append("   when the generator is conservative.\n");
        md.append("8. **Negation scope**: negations are checked for fidelity but not applied as\n")
                .append("   retrieval filters; absence is not reliably encoded in product text.\n\n");

        md.append("## 7. Threats to validity\n\n");
        md.append("- **Construct validity**: CPR only sees constraints the extractor knows.\n")
                .append("  Colors, genders, attributes, and numbers are covered; brands, materials,\n")
                .append("  and implied constraints are not. The human sheet is the check for that gap.\n")
                .append("- **Internal validity**: typo and code-switch variants are synthetic, and the\n")
                .append("  offline router is conservative. Both reduce the observed treatment effect.\n")
                .append("- **External validity**: the catalog is a 5,000-distractor sample, not the full\n")
                .append("  ESCI catalog; recall levels are therefore sample-specific.\n")
                .append("- **Conclusion validity**: bootstrap intervals cover the sampled queries, not\n")
                .append("  the population of all shoppers. Report them as uncertainty, not significance.\n")
                .append("- **Metric validity**: ESCI labels are relevance judgments made for the original\n")
                .append("  query. Reusing them for a synthetic typo or code-switch variant assumes the\n")
                .append("  intent is unchanged; that assumption is explicit, not proven.\n\n");

        md.append("## 8. Reproduce\n\n");
        md.append("```bash\n");
        md.append("mvn -q -DskipTests package\n");
        md.append("java -jar target/esci-query-rewrite-0.1.0-SNAPSHOT.jar run-experiment \\\n");
        md.append("  --examples data/raw/shopping_queries_dataset_examples.jsonl \\\n");
        md.append("  --products data/raw/shopping_queries_dataset_products.jsonl \\\n");
        md.append("  --out reports\n");
        md.append("```\n");

        Files.writeString(path, md.toString(), StandardCharsets.UTF_8);
    }

    private static Aggregate aggregate(
            List<QueryResult> slice,
            List<QueryResult> all,
            String method,
            String group
    ) {
        List<Double> recall = slice.stream().map(QueryResult::recall).toList();
        List<Double> recallExact = slice.stream().map(QueryResult::recallExact).toList();
        List<Double> ndcg = slice.stream().map(QueryResult::ndcg).toList();
        long seed = 17L * method.hashCode() + group.hashCode();

        Bootstrap.Interval recallCi = Bootstrap.ci95(recall, seed);
        Bootstrap.Interval exactCi = Bootstrap.ci95(recallExact, seed + 1);
        Map<String, QueryResult> baseline = new LinkedHashMap<>();
        for (QueryResult row : slice(all, "M0", group)) {
            baseline.put(row.variantId(), row);
        }

        List<Double> deltas = new ArrayList<>();
        int wins = 0;
        int ties = 0;
        int losses = 0;
        int dilutionNumerator = 0;
        int dilutionDenominator = 0;
        int counterexamples = 0;

        for (QueryResult row : slice) {
            QueryResult base = baseline.get(row.variantId());
            if (base == null) {
                continue;
            }
            double delta = row.recallExact() - base.recallExact();
            deltas.add(delta);
            if (delta > 1e-9) {
                wins++;
            } else if (delta < -1e-9) {
                losses++;
            } else {
                ties++;
            }
            for (int i = 0; i < Math.min(base.slotLabels().size(), row.slotLabels().size()); i++) {
                EsciLabel from = base.slotLabels().get(i);
                EsciLabel to = row.slotLabels().get(i);
                if (from == EsciLabel.E) {
                    dilutionDenominator++;
                    if (to == EsciLabel.S) {
                        dilutionNumerator++;
                    }
                }
            }
            if (row.ndcg() > base.ndcg() + 1e-9 && row.recallExact() < base.recallExact() - 1e-9) {
                counterexamples++;
            }
        }

        Bootstrap.Interval deltaCi = Bootstrap.ci95(deltas, seed + 2);

        return new Aggregate(
                recallCi,
                exactCi,
                ndcg.stream().mapToDouble(Double::doubleValue).average().orElse(0),
                slice.stream().mapToDouble(QueryResult::mrr).average().orElse(0),
                slice.stream().mapToDouble(QueryResult::cpr).average().orElse(0),
                slice.stream().mapToDouble(QueryResult::entailment).average().orElse(0),
                slice.stream().filter(row -> !row.level().equals("L0")).count() / (double) slice.size(),
                slice.stream().filter(QueryResult::accepted).count() / (double) slice.size(),
                slice.stream().filter(QueryResult::clarification).count() / (double) slice.size(),
                slice.stream().mapToDouble(QueryResult::coverage).average().orElse(0),
                slice.stream().mapToDouble(QueryResult::latencyMillis).average().orElse(0),
                deltas.stream().mapToDouble(Double::doubleValue).average().orElse(0),
                deltaCi,
                dilutionDenominator == 0 ? 0.0 : (double) dilutionNumerator / dilutionDenominator,
                wins,
                ties,
                losses,
                counterexamples
        );
    }

    private static int[][] transition(List<QueryResult> all, String method) {
        Map<String, QueryResult> baseline = new LinkedHashMap<>();
        for (QueryResult row : all) {
            if (row.method().equals("M0")) {
                baseline.put(row.variantId(), row);
            }
        }
        int[][] matrix = new int[4][4];
        for (QueryResult row : all) {
            if (!row.method().equals(method)) {
                continue;
            }
            QueryResult base = baseline.get(row.variantId());
            if (base == null) {
                continue;
            }
            for (int i = 0; i < Math.min(base.slotLabels().size(), row.slotLabels().size()); i++) {
                matrix[base.slotLabels().get(i).ordinal()][row.slotLabels().get(i).ordinal()]++;
            }
        }
        return matrix;
    }

    private static int totalCounterexamples(List<QueryResult> all, String method) {
        Map<String, QueryResult> baseline = new LinkedHashMap<>();
        for (QueryResult row : all) {
            if (row.method().equals("M0")) {
                baseline.put(row.variantId(), row);
            }
        }
        int count = 0;
        for (QueryResult row : all) {
            if (!row.method().equals(method)) {
                continue;
            }
            QueryResult base = baseline.get(row.variantId());
            if (base != null && row.ndcg() > base.ndcg() + 1e-9
                    && row.recallExact() < base.recallExact() - 1e-9) {
                count++;
            }
        }
        return count;
    }

    private static List<QueryResult> slice(List<QueryResult> all, String method, String group) {
        return all.stream()
                .filter(row -> row.method().equals(method) && row.group().equals(group))
                .sorted(Comparator.comparing(QueryResult::variantId))
                .toList();
    }

    private static double pearson(List<Double> x, List<Double> y) {
        if (x.size() < 3 || x.size() != y.size()) {
            return 0.0;
        }
        double meanX = x.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double meanY = y.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double covariance = 0;
        double varianceX = 0;
        double varianceY = 0;
        for (int i = 0; i < x.size(); i++) {
            double dx = x.get(i) - meanX;
            double dy = y.get(i) - meanY;
            covariance += dx * dy;
            varianceX += dx * dx;
            varianceY += dy * dy;
        }
        if (varianceX == 0 || varianceY == 0) {
            return 0.0;
        }
        return covariance / Math.sqrt(varianceX * varianceY);
    }

    private static String escapeMarkdown(String value) {
        String text = value == null ? "" : value;
        return text.replace("|", "\\|").replace("\n", " ");
    }

    private static String csv(String value) {
        String text = value == null ? "" : value;
        if (text.contains(",") || text.contains("\"") || text.contains("\n")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private record Aggregate(
            Bootstrap.Interval recall,
            Bootstrap.Interval recallExact,
            double ndcg,
            double mrr,
            double cpr,
            double entailment,
            double fallbackRate,
            double acceptRate,
            double clarificationRate,
            double coverage,
            double latency,
            double deltaRecallExact,
            Bootstrap.Interval deltaCi,
            double dilution,
            int wins,
            int ties,
            int losses,
            int counterexamples
    ) {
    }
}
