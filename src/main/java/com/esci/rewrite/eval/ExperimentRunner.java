package com.esci.rewrite.eval;

import com.esci.rewrite.config.AppConfig;
import com.esci.rewrite.gate.FallbackLevel;
import com.esci.rewrite.gate.GateOutcome;
import com.esci.rewrite.gate.RewriteGate;
import com.esci.rewrite.index.Bm25Index;
import com.esci.rewrite.index.DenseIndex;
import com.esci.rewrite.index.HybridRetriever;
import com.esci.rewrite.index.ProductStore;
import com.esci.rewrite.llm.LlmGateway;
import com.esci.rewrite.model.EsciLabel;
import com.esci.rewrite.model.ProductDoc;
import com.esci.rewrite.model.QueryVariant;
import com.esci.rewrite.rewrite.CatalogVocabulary;
import com.esci.rewrite.rewrite.IntentConstraints;
import com.esci.rewrite.rewrite.M0Rewriter;
import com.esci.rewrite.rewrite.M1Rewriter;
import com.esci.rewrite.rewrite.M2Rewriter;
import com.esci.rewrite.rewrite.M3Rewriter;
import com.esci.rewrite.rewrite.RewriteContext;
import com.esci.rewrite.rewrite.RewriteProposal;
import com.esci.rewrite.rewrite.RewriteResult;
import com.esci.rewrite.rewrite.Rewriter;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Runs the full method x group matrix. */
public final class ExperimentRunner implements Closeable {

    private static final int TOP_K = 10;

    public record LocaleIndex(
            String locale,
            CatalogVocabulary vocabulary,
            ProductStore store,
            Bm25Index bm25,
            DenseIndex dense,
            HybridRetriever retriever
    ) implements Closeable {
        @Override
        public void close() throws IOException {
            bm25.close();
        }
    }

    private final Map<String, LocaleIndex> indexes = new LinkedHashMap<>();
    private final RewriteGate gate;
    private final LlmGateway gateway;

    public ExperimentRunner(List<ProductDoc> products, LlmGateway gateway) throws IOException {
        this.gateway = gateway;
        this.gate = new RewriteGate();

        Map<String, List<ProductDoc>> byLocale = new LinkedHashMap<>();
        for (ProductDoc product : products) {
            String locale = normalize(product.locale());
            if (!List.of("us", "es", "jp", "zh").contains(locale)) {
                continue;
            }
            byLocale.computeIfAbsent(locale, key -> new ArrayList<>()).add(product);
        }

        for (Map.Entry<String, List<ProductDoc>> entry : byLocale.entrySet()) {
            String locale = entry.getKey();
            List<ProductDoc> docs = entry.getValue();
            ProductStore store = new ProductStore(locale);
            store.addAll(docs);

            Bm25Index bm25 = new Bm25Index(locale);
            bm25.addAll(docs);
            bm25.commit();

            DenseIndex dense = new DenseIndex(locale);
            dense.addAll(docs);

            CatalogVocabulary vocabulary = CatalogVocabulary.build(locale, docs);
            HybridRetriever retriever = new HybridRetriever(bm25, dense, store);
            indexes.put(locale, new LocaleIndex(locale, vocabulary, store, bm25, dense, retriever));
        }
    }

    public List<QueryResult> run(List<QueryVariant> variants) {
        Map<String, Rewriter> rewriters = new LinkedHashMap<>();
        rewriters.put("M0", new M0Rewriter());
        rewriters.put("M1", new M1Rewriter());
        rewriters.put("M2", new M2Rewriter());
        rewriters.put("M3", new M3Rewriter());

        List<QueryResult> results = new ArrayList<>(variants.size() * rewriters.size());
        for (QueryVariant variant : variants) {
            String indexLocale = "code_switch".equalsIgnoreCase(variant.group()) ? "us" : variant.locale();
            LocaleIndex index = indexes.get(indexLocale);
            if (index == null) {
                continue;
            }
            RewriteContext context = new RewriteContext(index.vocabulary(), gateway);
            Map<String, EsciLabel> labels = RankingMetrics.index(variant.judged());

            for (Map.Entry<String, Rewriter> entry : rewriters.entrySet()) {
                results.add(evaluate(variant, entry.getValue(), entry.getKey(), context, index, labels));
            }
        }
        return results;
    }

    private QueryResult evaluate(
            QueryVariant variant,
            Rewriter rewriter,
            String method,
            RewriteContext context,
            LocaleIndex index,
            Map<String, EsciLabel> labels
    ) {
        RewriteResult rewrite = rewriter.rewrite(variant, context);
        RewriteProposal proposal = rewrite.proposal();
        String rewrittenQuery = queryText(proposal);
        IntentConstraints.Extracted intended = IntentConstraints.extract(variant.text());

        FallbackLevel level = FallbackLevel.L0;
        boolean accepted = true;
        boolean clarification = false;
        String failures = "";
        List<String> productIds;

        if ("M0".equals(method) || "M1".equals(method)) {
            productIds = retrieve(index, proposal, variant.text(), FallbackLevel.L0, intended).productIds();
        } else {
            int originalHits = index.retriever().search(variant.text(), TOP_K, List.of(), List.of()).productIds().size();
            int rewrittenHits = index.retriever()
                    .search(rewrittenQuery, TOP_K, proposal.constraints(), proposal.negations())
                    .productIds().size();
            GateOutcome outcome = gate.evaluate(rewrite, variant, originalHits, rewrittenHits);
            level = outcome.level();
            accepted = outcome.accepted();
            clarification = outcome.clarification();
            failures = String.join("; ", outcome.failures());
            productIds = retrieve(index, proposal, variant.text(), level, intended).productIds();
        }

        List<String> distinct = productIds.stream().distinct().limit(TOP_K).toList();
        List<EsciLabel> slotLabels = new ArrayList<>(distinct.size());
        Map<EsciLabel, Integer> topLabels = new EnumMap<>(EsciLabel.class);
        for (String productId : distinct) {
            EsciLabel label = labels.getOrDefault(productId, EsciLabel.I);
            slotLabels.add(label);
            topLabels.merge(label, 1, Integer::sum);
        }

        String fidelityText = rewrittenQuery;
        double cpr = FidelityMetrics.cpr(intended.hard(), fidelityText);
        double entailment = RewriteGate.entailment(variant.text(), fidelityText);

        return new QueryResult(
                variant.variantId(),
                variant.sourceQueryId(),
                variant.group(),
                variant.defectType(),
                method,
                variant.text(),
                rewrittenQuery,
                level.name(),
                accepted,
                clarification,
                failures,
                RankingMetrics.recallAtK(distinct, labels, TOP_K),
                RankingMetrics.recallExactAtK(distinct, labels, TOP_K),
                RankingMetrics.ndcgAtK(distinct, labels, TOP_K),
                RankingMetrics.mrrExact(distinct, labels),
                topLabels,
                slotLabels,
                distinct,
                cpr,
                entailment,
                index.vocabulary().coverage(variant.text()),
                rewrite.latencyMillis(),
                rewrite.backend(),
                proposal.expansions().size()
        );
    }

    private HybridRetriever.SearchResult retrieve(
            LocaleIndex index,
            RewriteProposal proposal,
            String original,
            FallbackLevel level,
            IntentConstraints.Extracted intended
    ) {
        return switch (level) {
            case L0 -> index.retriever().fuse(
                    queries(proposal), TOP_K, proposal.constraints(), proposal.negations());
            case L1 -> index.retriever().fuse(
                    queries(proposal), TOP_K, intended.hard(), intended.negations());
            case L2 -> index.retriever().fuse(
                    List.of(queryText(proposal), original), TOP_K, intended.hard(), intended.negations());
            case L3, L4 -> index.retriever().search(original, TOP_K, List.of(), List.of());
        };
    }

    private static List<String> queries(RewriteProposal proposal) {
        LinkedHashSet<String> queries = new LinkedHashSet<>();
        queries.add(queryText(proposal));
        for (String sub : proposal.subQueries()) {
            if (!sub.isBlank()) {
                queries.add(sub);
            }
        }
        return new ArrayList<>(queries);
    }

    public static String queryText(RewriteProposal proposal) {
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        if (!proposal.coreQuery().isBlank()) {
            parts.add(proposal.coreQuery());
        }
        for (String expansion : proposal.expansions()) {
            if (!expansion.isBlank()) {
                parts.add(expansion);
            }
        }
        return String.join(" ", parts);
    }

    public LocaleIndex index(String locale) {
        return indexes.get(normalize(locale));
    }

    public Map<String, LocaleIndex> indexes() {
        return Map.copyOf(indexes);
    }

    private static String normalize(String locale) {
        String normalized = locale == null ? "" : locale.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "en", "en_us" -> "us";
            case "ja", "ja_jp" -> "jp";
            case "es_es" -> "es";
            case "mixed", "cs" -> "code_switch";
            default -> normalized;
        };
    }

    @Override
    public void close() throws IOException {
        for (LocaleIndex index : indexes.values()) {
            index.close();
        }
    }
}
