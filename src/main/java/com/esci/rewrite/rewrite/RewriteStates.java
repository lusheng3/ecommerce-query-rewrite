package com.esci.rewrite.rewrite;

import com.esci.rewrite.llm.DecisionQuestion;
import com.esci.rewrite.llm.DecisionRequest;
import com.esci.rewrite.model.QueryVariant;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the replayable state and typed questions for the routing decision.
 */
public final class RewriteStates {

    private RewriteStates() {
    }

    public static String state(QueryVariant variant, CatalogVocabulary vocabulary) {
        double coverage = vocabulary == null ? 0.0 : vocabulary.coverage(variant.text());
        return String.join("\n",
                "query=" + variant.text(),
                "locale=" + variant.locale(),
                "defect=" + variant.defectType(),
                "coverage=" + String.format(java.util.Locale.ROOT, "%.3f", coverage)
        );
    }

    public static DecisionRequest request(QueryVariant variant, CatalogVocabulary vocabulary) {
        Map<String, DecisionQuestion> questions = new LinkedHashMap<>();

        questions.put("route", DecisionQuestion.choice(
                "Decide whether the query should be rewritten before retrieval.",
                Map.of(
                        "keep", "the query is already specific and uses catalog vocabulary",
                        "rewrite", "the query has a typo, mixed script, or out-of-vocabulary terms",
                        "clarify", "the query is too broad and has more than one plausible intent"
                )
        ));

        questions.put("ambiguity", DecisionQuestion.choice(
                "Does the query carry more than one shopping intent?",
                Map.of(
                        "single", "one dominant product intent",
                        "multi", "two or more plausible intents that should be fused"
                )
        ));

        questions.put("rewrite_strength", DecisionQuestion.choice(
                "How aggressive should the rewrite be?",
                Map.of(
                        "minimal", "only fix surface errors, keep every token",
                        "moderate", "correct errors and align vocabulary, keep constraints",
                        "broad", "expand synonyms freely"
                )
        ));

        questions.put("risk", DecisionQuestion.choice(
                "How risky is a rewrite for this query?",
                Map.of(
                        "low", "constraints and vocabulary are well understood",
                        "high", "the query is short or mostly out of catalog vocabulary"
                )
        ));

        return new DecisionRequest(state(variant, vocabulary), questions);
    }
}
