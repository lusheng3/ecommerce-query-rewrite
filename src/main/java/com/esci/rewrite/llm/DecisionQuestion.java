package com.esci.rewrite.llm;

import java.util.Map;

/**
 * One typed question in the decision protocol.
 *
 * <p>Shape mirrors the TypeSafe "System One" request: a question has a type
 * ({@code choice}), free-form instructions, and an explicit criteria map. The
 * criteria map is what makes the decision auditable: each option must be
 * described before the model may choose it.
 */
public record DecisionQuestion(String type, String instructions, Map<String, String> criteria) {

    public DecisionQuestion {
        type = type == null || type.isBlank() ? "choice" : type;
        instructions = instructions == null ? "" : instructions;
        criteria = criteria == null ? Map.of() : Map.copyOf(criteria);
    }

    public static DecisionQuestion choice(String instructions, Map<String, String> criteria) {
        return new DecisionQuestion("choice", instructions, criteria);
    }
}
