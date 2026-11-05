package com.esci.rewrite.eval;

import com.esci.rewrite.rewrite.Lexicon;

import java.util.List;
import java.util.Locale;

/** Fidelity measures that are independent of the ranking metrics. */
public final class FidelityMetrics {

    private FidelityMetrics() {
    }

    /**
     * Constraint Preservation Rate: fraction of the hard constraints detected in
     * the original query that survive in the rewrite.
     */
    public static double cpr(List<String> intended, String rewrittenText) {
        if (intended == null || intended.isEmpty()) {
            return 1.0;
        }
        String text = rewrittenText == null ? "" : rewrittenText.toLowerCase(Locale.ROOT);
        long kept = intended.stream().filter(constraint -> appears(text, constraint)).count();
        return (double) kept / intended.size();
    }

    /** Negation preservation: 1 only when no negated term leaked into the rewrite. */
    public static double negationPreservation(List<String> negations, String rewrittenText) {
        if (negations == null || negations.isEmpty()) {
            return 1.0;
        }
        String text = rewrittenText == null ? "" : rewrittenText.toLowerCase(Locale.ROOT);
        long leaked = negations.stream().filter(negation -> text.contains(negation.toLowerCase(Locale.ROOT))).count();
        return 1.0 - (double) leaked / negations.size();
    }

    private static boolean appears(String text, String constraint) {
        String normalized = constraint == null ? "" : constraint.toLowerCase(Locale.ROOT).trim();
        if (normalized.isEmpty() || text.contains(normalized)) {
            return true;
        }
        String english = Lexicon.toEnglish(normalized, "es");
        if (text.contains(english.toLowerCase(Locale.ROOT))) {
            return true;
        }
        english = Lexicon.toEnglish(normalized, "jp");
        if (text.contains(english.toLowerCase(Locale.ROOT))) {
            return true;
        }
        String japanese = Lexicon.fromEnglish(normalized, "jp");
        if (!japanese.isBlank() && text.contains(japanese.toLowerCase(Locale.ROOT))) {
            return true;
        }
        String spanish = Lexicon.fromEnglish(normalized, "es");
        return !spanish.isBlank() && text.contains(spanish.toLowerCase(Locale.ROOT));
    }
}
