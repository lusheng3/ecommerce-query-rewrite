package com.esci.rewrite.llm;

import java.util.Map;

/**
 * Protocol-level response. Answers are keyed by question name.
 */
public record DecisionResponse(Map<String, DecisionAnswer> answers, String backend) {

    public DecisionResponse {
        answers = answers == null ? Map.of() : Map.copyOf(answers);
        backend = backend == null ? "unknown" : backend;
    }

    public DecisionAnswer answer(String name) {
        return answers.getOrDefault(name, DecisionAnswer.of("", 0.0));
    }
}
