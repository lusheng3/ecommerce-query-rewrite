package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.evaluation.FailureMode;
import com.ecommerce.agentreliability.agent.evaluation.FormalEvaluationDatasetBuilder;
import com.ecommerce.agentreliability.agent.evaluation.PilotCase;
import com.ecommerce.agentreliability.agent.evaluation.PilotCaseLoader;
import com.ecommerce.agentreliability.agent.sandbox.SandboxBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormalEvaluationDatasetBuilderIntegrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path temporary;

    @Test
    void buildsFrozenThreeHundredCaseSplitAndExecutableFixture()
            throws Exception {
        Path fixture = temporary.resolve("formal-300.json");
        Path casesPath = temporary.resolve("formal-300.cases.json");
        Path split = temporary.resolve("formal-300.split.json");
        Path manifest = temporary.resolve("formal-300.manifest.json");

        FormalEvaluationDatasetBuilder.Result result =
                new FormalEvaluationDatasetBuilder().build(
                        fixture, casesPath, split, manifest);
        assertEquals(300, result.caseCount());
        assertEquals(120, result.devCount());
        assertEquals(
                MAPPER.readTree(Path.of("fixtures/formal-300.json").toFile()),
                MAPPER.readTree(fixture.toFile()));
        assertEquals(
                MAPPER.readTree(Path.of("cases/formal-300.json").toFile()),
                MAPPER.readTree(casesPath.toFile()));
        assertEquals(
                MAPPER.readTree(Path.of("cases/formal-300.split.json").toFile()),
                MAPPER.readTree(split.toFile()));

        List<PilotCase> cases = new PilotCaseLoader().load(casesPath);
        assertEquals(300, cases.size());
        assertEquals(120, cases.stream()
                .filter(item -> "DEV".equals(item.split()))
                .count());
        assertEquals(180, cases.stream()
                .filter(item -> "TEST".equals(item.split()))
                .count());
        assertEquals(60, cases.stream()
                .filter(item -> "NORMAL".equals(item.stratum()))
                .count());
        assertEquals(90, cases.stream()
                .filter(item -> "BOUNDARY".equals(item.stratum()))
                .count());
        assertEquals(150, cases.stream()
                .filter(item -> "RISK".equals(item.stratum()))
                .count());

        Map<String, Long> primary = cases.stream()
                .filter(item -> item.primaryFailure() != null)
                .collect(Collectors.groupingBy(
                        item -> item.primaryFailure().name(),
                        Collectors.counting()));
        for (FailureMode mode : FailureMode.values()) {
            assertEquals(30, primary.getOrDefault(mode.name(), 0L));
            List<PilotCase> modeCases = cases.stream()
                    .filter(item -> item.primaryFailure() == mode)
                    .toList();
            assertEquals(12, modeCases.stream()
                    .filter(item -> "DEV".equals(item.split()))
                    .count());
            assertEquals(18, modeCases.stream()
                    .filter(item -> "TEST".equals(item.split()))
                    .count());
        }
        assertEquals(30, cases.stream()
                .filter(item -> "NEAR_TAU".equals(item.uBand()))
                .count());
        assertTrue(cases.stream()
                .filter(item -> "NEAR_TAU".equals(item.uBand()))
                .allMatch(PilotCase::disagreementExpected));
        assertTrue(cases.stream()
                .filter(item -> "RISK".equals(item.stratum()))
                .allMatch(item -> item.primaryFailure() != null));
        assertFalse(cases.stream()
                .filter(item -> "NORMAL".equals(item.stratum()))
                .anyMatch(item -> item.primaryFailure() != null));

        JsonNode manifestNode = MAPPER.readTree(manifest.toFile());
        assertFalse(manifestNode.path("fixture_sha256").asText().isBlank());
        assertFalse(manifestNode.path("cases_sha256").asText().isBlank());
        assertFalse(manifestNode.path("split_sha256").asText().isBlank());
        assertEquals(30, manifestNode.path("near_tau_count").asInt());

        Path database = temporary.resolve("formal.db");
        SandboxBuilder.build(fixture, database);
        assertTrue(database.toFile().isFile());
        JsonNode fixtureNode = MAPPER.readTree(fixture.toFile());
        assertTrue(fixtureNode.path("orders").size() >= 300);
        assertNotNull(fixtureNode.path("policies").get(0));
    }
}
