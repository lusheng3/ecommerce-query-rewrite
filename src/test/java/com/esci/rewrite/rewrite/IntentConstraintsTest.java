package com.esci.rewrite.rewrite;

import com.esci.rewrite.eval.FidelityMetrics;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntentConstraintsTest {

    @Test
    void extractsColorGenderAndAttribute() {
        IntentConstraints.Extracted extracted = IntentConstraints.extract("black waterproof women jacket");
        assertTrue(extracted.hard().contains("black"));
        assertTrue(extracted.hard().contains("waterproof"));
        assertTrue(extracted.hard().contains("women"));
    }

    @Test
    void extractsNegatedTerm() {
        IntentConstraints.Extracted extracted = IntentConstraints.extract("headphones without microphone");
        assertTrue(extracted.negations().contains("microphone"));
    }

    @Test
    void doesNotTreatLeadingZeroProductWordAsNumber() {
        IntentConstraints.Extracted extracted = IntentConstraints.extract("0rgans only");
        assertTrue(extracted.hard().isEmpty());
    }

    @Test
    void cprIsOneWhenThereAreNoConstraints() {
        assertEquals(1.0, FidelityMetrics.cpr(java.util.List.of(), "anything"), 1e-9);
    }
}
