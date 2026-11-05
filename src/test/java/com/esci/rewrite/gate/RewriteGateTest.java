package com.esci.rewrite.gate;

import com.esci.rewrite.model.QueryVariant;
import com.esci.rewrite.rewrite.RewriteProposal;
import com.esci.rewrite.rewrite.RewriteResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewriteGateTest {

    private final RewriteGate gate = new RewriteGate(0.55, 0.25, 0.5);

    private static QueryVariant variant(String text) {
        return new QueryVariant("v", "q", text, "us", "us", "clean", List.of());
    }

    private static RewriteResult result(String original, String core, double confidence) {
        return new RewriteResult("M3", original,
                new RewriteProposal(core, List.of(), List.of(), List.of(), List.of(), confidence, "test"),
                "test", 0);
    }

    @Test
    void acceptsACompliantRewrite() {
        GateOutcome outcome = gate.evaluate(
                result("waterproof jacket", "waterproof jacket", 0.9),
                variant("waterproof jacket"), 10, 10);
        assertEquals(FallbackLevel.L0, outcome.level());
        assertTrue(outcome.accepted());
    }

    @Test
    void vetoesADroppedHardConstraint() {
        GateOutcome outcome = gate.evaluate(
                result("waterproof jacket", "jacket", 0.9),
                variant("waterproof jacket"), 10, 10);
        assertEquals(FallbackLevel.L1, outcome.level());
        assertTrue(outcome.failures().stream().anyMatch(failure -> failure.contains("missing")));
    }

    @Test
    void vetoesALeakedNegation() {
        GateOutcome outcome = gate.evaluate(
                result("no wireless headphones", "wireless headphones", 0.9),
                variant("no wireless headphones"), 10, 10);
        assertEquals(FallbackLevel.L1, outcome.level());
        assertTrue(outcome.failures().stream().anyMatch(failure -> failure.contains("negation")));
    }

    @Test
    void lowConfidenceTriggersDualPathFallback() {
        GateOutcome outcome = gate.evaluate(
                result("waterproof jacket", "waterproof jacket", 0.2),
                variant("waterproof jacket"), 10, 10);
        assertEquals(FallbackLevel.L2, outcome.level());
    }

    @Test
    void collapsedCandidateSetFallsBackToOriginal() {
        GateOutcome outcome = gate.evaluate(
                result("waterproof jacket", "waterproof jacket", 0.9),
                variant("waterproof jacket"), 10, 1);
        assertEquals(FallbackLevel.L3, outcome.level());
    }

    @Test
    void emptyRewriteFallsBackToOriginal() {
        GateOutcome outcome = gate.evaluate(
                result("waterproof jacket", "", 0.9),
                variant("waterproof jacket"), 10, 10);
        assertEquals(FallbackLevel.L3, outcome.level());
    }
}
