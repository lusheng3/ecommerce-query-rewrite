package com.esci.rewrite.llm;

import java.util.Map;

/**
 * A single decision request: immutable state plus typed questions.
 *
 * <p>The state is a self-contained description of the query and the catalog
 * evidence available at decision time. No hidden conversation state is used, so
 * every call is replayable and cacheable.
 */
public record DecisionRequest(String state, Map<String, DecisionQuestion> questions) {

    public DecisionRequest {
        state = state == null ? "" : state;
        questions = questions == null ? Map.of() : Map.copyOf(questions);
    }
}
