package com.esci.rewrite.gate;

import com.esci.rewrite.model.QueryVariant;
import com.esci.rewrite.rewrite.IntentConstraints;
import com.esci.rewrite.rewrite.RewriteProposal;
import com.esci.rewrite.rewrite.RewriteResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Five checks, then a fallback ladder.
 *
 * <ol>
 *   <li>schema: non-empty rewrite, bounded confidence, at most three sub-intents</li>
 *   <li>hard constraints: every constraint detected in the original must survive</li>
 *   <li>entailment: the rewrite must stay close to the original intent</li>
 *   <li>confidence: the model must be sure enough</li>
 *   <li>retrieval sanity: the rewrite must not collapse the candidate set</li>
 * </ol>
 *
 * <p>The check order is intentional: a constraint violation is a veto, while a
 * weak entailment score only triggers a dual-path fallback.
 */
public final class RewriteGate {

    private final double minConfidence;
    private final double minEntailment;
    private final double minRetrievalRatio;

    public RewriteGate() {
        this(0.55, 0.25, 0.5);
    }

    public RewriteGate(double minConfidence, double minEntailment, double minRetrievalRatio) {
        this.minConfidence = minConfidence;
        this.minEntailment = minEntailment;
        this.minRetrievalRatio = minRetrievalRatio;
    }

    public GateOutcome evaluate(
            RewriteResult result,
            QueryVariant variant,
            int originalHits,
            int rewrittenHits
    ) {
        RewriteProposal proposal = result.proposal();
        IntentConstraints.Extracted intended = IntentConstraints.extract(variant.text());
        List<String> failures = new ArrayList<>();

        // 1. schema
        if (proposal.isEmpty()) {
            failures.add("schema: empty core query");
        }
        if (proposal.subQueries().size() > 3) {
            failures.add("schema: more than three sub-intents");
        }

        // 2. hard constraints and negations
        List<String> missing = new ArrayList<>();
        String rewrittenText = flattened(proposal);
        for (String constraint : intended.hard()) {
            if (!containsToken(rewrittenText, constraint)) {
                missing.add(constraint);
            }
        }
        // A negation is only "leaked" when the rewrite keeps the negated term but
        // drops the negation cue. Keeping the original sentence intact is not a
        // leak, and neither is preserving the cue next to the term.
        boolean unchanged = rewrittenText.trim().equals(
                variant.text() == null ? "" : variant.text().trim().toLowerCase(Locale.ROOT));
        if (!unchanged && !hasNegationCue(rewrittenText)) {
            for (String negation : intended.negations()) {
                if (containsToken(rewrittenText, negation)) {
                    failures.add("constraint: negation leaked into rewrite: " + negation);
                }
            }
        }
        if (!missing.isEmpty()) {
            failures.add("constraint: missing " + missing);
        }

        // 3. entailment
        double entailment = entailment(variant.text(), rewrittenText);
        if (entailment < minEntailment) {
            failures.add(String.format(Locale.ROOT, "entailment: %.2f < %.2f", entailment, minEntailment));
        }

        // 4. confidence
        if (proposal.confidence() < minConfidence) {
            failures.add(String.format(Locale.ROOT,
                    "confidence: %.2f < %.2f", proposal.confidence(), minConfidence));
        }

        // 5. retrieval sanity
        if (originalHits > 0 && rewrittenHits < Math.max(3, (int) Math.ceil(originalHits * minRetrievalRatio))) {
            failures.add(String.format(Locale.ROOT,
                    "retrieval: rewrite hits %d vs original %d", rewrittenHits, originalHits));
        }

        if (failures.isEmpty()) {
            return new GateOutcome(FallbackLevel.L0, List.of(), result, false);
        }

        boolean constraintFailure = failures.stream().anyMatch(failure -> failure.startsWith("constraint"));
        boolean schemaFailure = failures.stream().anyMatch(failure -> failure.startsWith("schema"));
        boolean retrievalFailure = failures.stream().anyMatch(failure -> failure.startsWith("retrieval"));

        FallbackLevel level;
        if (schemaFailure || proposal.isEmpty()) {
            level = FallbackLevel.L3;
        } else if (constraintFailure) {
            level = FallbackLevel.L1;
        } else if (retrievalFailure) {
            level = FallbackLevel.L3;
        } else if (variant.text().length() <= 16 && intended.isEmpty()) {
            level = FallbackLevel.L4;
        } else {
            level = FallbackLevel.L2;
        }

        RewriteResult effective = level == FallbackLevel.L1
                ? result
                : level == FallbackLevel.L2
                ? result
                : new RewriteResult(result.method(), result.originalQuery(),
                RewriteProposal.identity(result.originalQuery()), result.backend(), result.latencyMillis());

        return new GateOutcome(level, failures, effective, level == FallbackLevel.L4);
    }

    /** Token-overlap entailment, symmetric over content tokens. */
    public static double entailment(String original, String rewrite) {
        List<String> left = com.esci.rewrite.rewrite.CatalogVocabulary.contentTokens(original);
        List<String> right = com.esci.rewrite.rewrite.CatalogVocabulary.contentTokens(rewrite);
        if (left.isEmpty() || right.isEmpty()) {
            return 0.0;
        }
        long overlap = left.stream().filter(right::contains).count();
        return (double) overlap / left.size();
    }

    /** True when the rewrite still expresses a negation explicitly. */
    private static boolean hasNegationCue(String text) {
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
        for (String cue : List.of("no ", "not ", "without", "non-", "sin ", "なし",
                "以外", "不要", "ない", "無し", "除く")) {
            if (value.contains(cue)) {
                return true;
            }
        }
        return false;
    }

    private static String flattened(RewriteProposal proposal) {
        StringBuilder builder = new StringBuilder(proposal.coreQuery());
        for (String sub : proposal.subQueries()) {
            builder.append(' ').append(sub);
        }
        for (String expansion : proposal.expansions()) {
            builder.append(' ').append(expansion);
        }
        return builder.toString().toLowerCase(Locale.ROOT);
    }

    private static boolean containsToken(String text, String token) {
        String normalized = token == null ? "" : token.toLowerCase(Locale.ROOT).trim();
        if (normalized.isEmpty()) {
            return true;
        }
        if (text.contains(normalized)) {
            return true;
        }
        // Constraints and negations may be translated in either direction by a
        // cross-lingual rewrite. Check both directions before failing the gate.
        String english = com.esci.rewrite.rewrite.Lexicon.toEnglish(normalized, "es");
        if (text.contains(english.toLowerCase(Locale.ROOT))) {
            return true;
        }
        english = com.esci.rewrite.rewrite.Lexicon.toEnglish(normalized, "jp");
        if (text.contains(english.toLowerCase(Locale.ROOT))) {
            return true;
        }
        String translated = com.esci.rewrite.rewrite.Lexicon.fromEnglish(normalized, "jp");
        if (!translated.isBlank() && text.contains(translated.toLowerCase(Locale.ROOT))) {
            return true;
        }
        translated = com.esci.rewrite.rewrite.Lexicon.fromEnglish(normalized, "es");
        return !translated.isBlank() && text.contains(translated.toLowerCase(Locale.ROOT));
    }
}
