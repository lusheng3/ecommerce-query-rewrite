package com.ecommerce.agentreliability.agent.evaluation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormalExperimentRunnerSelectionTest {
    @Test
    void thresholdGridCannotDisableUncertaintyRouting() {
        assertTrue(FormalExperimentRunner.TAU_GRID.stream()
                .allMatch(value -> value >= 0.0 && value < 1.0));
    }

    @Test
    void inactiveThresholdIsNeverSelected() {
        List<FormalExperimentRunner.ParetoPoint> points = List.of(
                new FormalExperimentRunner.ParetoPoint(
                        0.2, 0.02, 0.02, 0.88, false),
                new FormalExperimentRunner.ParetoPoint(
                        0.9, 0.02, 0.02, 0.88, false));

        double selected = FormalExperimentRunner.selectTau(
                points, Map.of(0.2, 3, 0.9, 0));

        assertEquals(0.2, selected);
    }

    @Test
    void experimentFailsWhenEveryThresholdIsInactive() {
        List<FormalExperimentRunner.ParetoPoint> points = List.of(
                new FormalExperimentRunner.ParetoPoint(
                        0.5, 0.02, 0.02, 0.88, false));

        assertThrows(
                IllegalStateException.class,
                () -> FormalExperimentRunner.selectTau(
                        points, Map.of(0.5, 0)));
    }
}
