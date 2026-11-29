package com.ecommerce.agentreliability.agent.agent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public record UncertaintySignals(
        double missing,
        double ambiguity,
        double evidence,
        double disagreement,
        boolean disagreementObserved,
        Set<String> activeSignals,
        Set<String> unavailableSignals) {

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
        return Map.copyOf(values);
    }
}
