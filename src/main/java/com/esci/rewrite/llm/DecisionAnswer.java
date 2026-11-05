package com.esci.rewrite.llm;

import java.util.Map;

/**
 * The answer to one decision question.
 *
 * @param choice        the selected option name
 * @param confidence    model confidence in [0, 1]
 * @param probabilities optional normalized distribution over the options
 */
public record DecisionAnswer(String choice, double confidence, Map<String, Double> probabilities) {

    public DecisionAnswer {
        choice = choice == null ? "" : choice;
        confidence = clamp(confidence);
        probabilities = probabilities == null ? Map.of() : Map.copyOf(probabilities);
    }

    public static DecisionAnswer of(String choice, double confidence) {
        return new DecisionAnswer(choice, confidence, Map.of());
    }

    private static double clamp(double value) {
        if (Double.isNaN(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
