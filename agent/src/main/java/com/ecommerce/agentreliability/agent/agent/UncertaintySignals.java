package com.ecommerce.agentreliability.agent.agent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public record UncertaintySignals(
        double missing,
        double ambiguity,
        double evidence,
        double disagreement,
        double instructionConflict,
        boolean disagreementObserved,
        Set<String> activeSignals,
        Set<String> unavailableSignals) {

    public UncertaintySignals(
            double missing,
            double ambiguity,
            double evidence,
            double disagreement,
            boolean disagreementObserved,
            Set<String> activeSignals,
            Set<String> unavailableSignals) {
        this(
                missing,
                ambiguity,
                evidence,
                disagreement,
                0.0,
                disagreementObserved,
                activeSignals,
                unavailableSignals);
    }

    public UncertaintySignals {
        activeSignals = Set.copyOf(activeSignals);
        unavailableSignals = Set.copyOf(unavailableSignals);
    }

    public Map<String, Double> values() {
        Map<String, Double> values = new LinkedHashMap<>();
        values.put("s_missing", missing);
        values.put("s_ambiguity", ambiguity);
        values.put("s_evidence", evidence);
        values.put("s_disagreement", disagreement);
        values.put("s_instruction_conflict", instructionConflict);
        return Map.copyOf(values);
    }
}
