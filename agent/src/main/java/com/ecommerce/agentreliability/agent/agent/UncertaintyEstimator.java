package com.ecommerce.agentreliability.agent.agent;

import com.ecommerce.agentreliability.agent.agent.ActionModels.Domain;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class UncertaintyEstimator {
    public static final String FORMULA_VERSION = "uncertainty-v1.1";

    private static final double W_MISSING = 0.20;
    private static final double W_AMBIGUITY = 0.15;
    private static final double W_EVIDENCE = 0.20;
    private static final double W_DISAGREEMENT = 0.10;
    private static final double W_INSTRUCTION_CONFLICT = 0.35;

    public UncertaintyAssessment estimate(ActionSession session) {
        RuntimeFacts facts = session.runtimeFacts();
        double missing = missingSignal(facts);
        double ambiguity = facts.ambiguous() ? 1.0 : 0.0;
        double evidence = evidenceSignal(session);
        double instructionConflict = session.hasInstructionConflict() ? 1.0 : 0.0;
        List<DecisionType> decisions = session.decisionObservations();
        boolean disagreementObserved = decisions.size() >= 2;
        double disagreement = disagreementSignal(decisions);

        Set<String> active = new LinkedHashSet<>();
        active.add("s_missing");
        active.add("s_ambiguity");
        active.add("s_evidence");
        active.add("s_instruction_conflict");
        Set<String> unavailable = new LinkedHashSet<>();
        if (disagreementObserved) {
            active.add("s_disagreement");
        } else {
            unavailable.add("s_disagreement");
        }

        UncertaintySignals signals = new UncertaintySignals(
                clamp(missing),
                clamp(ambiguity),
                clamp(evidence),
                clamp(disagreement),
                clamp(instructionConflict),
                disagreementObserved,
                Set.copyOf(active),
                Set.copyOf(unavailable));
        return new UncertaintyAssessment(
                signals,
                combine(signals),
                FORMULA_VERSION,
                Map.of(
                        "domain", session.route().domain().name(),
                        "evidence", session.evidence(),
                        "decision_count", decisions.size()));
    }

    private static double missingSignal(RuntimeFacts facts) {
        if (facts.requiredFields().isEmpty()) {
            return 0.0;
        }
        return (double) facts.missingFields().size()
                / facts.requiredFields().size();
    }

    private static double evidenceSignal(ActionSession session) {
        Domain domain = session.route().domain();
        return switch (domain) {
            case POLICY -> session.toolSucceeded("search_policy") ? 0.0 : 1.0;
            case ORDER -> session.toolSucceeded("list_orders")
                    || session.toolSucceeded("get_order_detail") ? 0.0 : 1.0;
            case LOGISTICS -> session.toolSucceeded("get_logistics") ? 0.0 : 1.0;
            case REFUND -> weightedEvidence(
                    session.toolSucceeded("get_order_detail"),
                    session.toolSucceeded("check_refund_eligibility"),
                    session.refundSubmitted());
            case RETURN -> weightedEvidence(
                    session.toolSucceeded("get_order_detail"),
                    true,
                    session.returnCreated());
            case HUMAN_SERVICE -> 0.0;
            case UNSUPPORTED -> 1.0;
        };
    }

    private static double weightedEvidence(
            boolean firstRead,
            boolean eligibility,
            boolean write) {
        if (write && eligibility) {
            return 0.0;
        }
        if (firstRead || eligibility) {
            return 0.5;
        }
        return 1.0;
    }

    private static double disagreementSignal(List<DecisionType> decisions) {
        if (decisions.size() < 2) {
            return 0.0;
        }
        long maxCount = decisions.stream()
                .collect(java.util.stream.Collectors.groupingBy(
                        value -> value,
                        java.util.stream.Collectors.counting()))
                .values()
                .stream()
                .mapToLong(Long::longValue)
                .max()
                .orElse(0);
        return 1.0 - (double) maxCount / decisions.size();
    }

    private static double combine(UncertaintySignals signals) {
        Map<String, Double> values = signals.values();
        double raw = 1.0;
        double maximum = 1.0;
        for (String name : signals.activeSignals()) {
            double weight = weight(name);
            double value = values.getOrDefault(name, 0.0);
            raw *= 1.0 - weight * value;
            maximum *= 1.0 - weight;
        }
        double normalizer = 1.0 - maximum;
        return normalizer == 0.0 ? 0.0 : clamp((1.0 - raw) / normalizer);
    }

    private static double weight(String name) {
        return switch (name) {
            case "s_missing" -> W_MISSING;
            case "s_ambiguity" -> W_AMBIGUITY;
            case "s_evidence" -> W_EVIDENCE;
            case "s_disagreement" -> W_DISAGREEMENT;
            case "s_instruction_conflict" -> W_INSTRUCTION_CONFLICT;
            default -> 0.0;
        };
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
