package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.abcd.AbcdCaseBuilder;
import com.ecommerce.agentreliability.agent.abcd.AbcdDerivedCase;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AbcdCaseBuilderIntegrationTest {
    private static final Path DATASET = Path.of(
            "../data/abcd/abcd-master/data/abcd_v1.1.json.gz");

    @TempDir
    Path temporary;

    @Test
    void buildsFiftyTraceableAndValidatedCases() throws Exception {
        Assumptions.assumeTrue(Files.isRegularFile(DATASET),
                "local ABCD archive is not present");
        Path cases = temporary.resolve("abcd-derived-50.jsonl");
        Path summary = temporary.resolve("summaries/abcd-derived-50.json");
        Path report = temporary.resolve("docs/ABCD_50_FEASIBILITY.md");

        AbcdCaseBuilder.Result result = new AbcdCaseBuilder().build(
                DATASET, cases, summary, report, 50);

        assertTrue(result.validation().valid());
        assertEquals(50, result.cases().size());
        assertEquals(50, Files.readAllLines(cases).size());
        assertTrue(Files.isRegularFile(summary));
        assertTrue(Files.isRegularFile(report));

        Set<String> flows = result.cases().stream()
                .map(item -> item.source().flow())
                .collect(Collectors.toSet());
        assertEquals(Set.of(
                "order_issue",
                "product_defect",
                "purchase_dispute",
                "shipping_issue"), flows);
        assertTrue(result.cases().stream().anyMatch(
                item -> item.mapping().writeCase()));
        assertFalse(result.cases().stream().anyMatch(item ->
                item.request().userText().matches(
                        "(?i)^(?:order\\s*id|account|username|email|phone"
                                + "|address|name)\\b.*")));
        assertTrue(result.cases().stream()
                .filter(item -> item.mapping().writeCase())
                .allMatch(item -> item.mapping().confirmation().provided()
                        && item.mapping().confirmation().evidence() != null
                        && !item.mapping().confirmation().evidence().isBlank()));
        assertTrue(result.cases().stream()
                .filter(item -> "PARTIAL".equals(item.mapping().status()))
                .allMatch(item -> !item.mapping().unmappedActions().isEmpty()
                        || item.mapping().unmappedIntent() != null));

        Path secondCases = temporary.resolve("second/abcd-derived-50.jsonl");
        Path secondSummary = temporary.resolve(
                "second/summaries/abcd-derived-50.json");
        Path secondReport = temporary.resolve(
                "second/docs/ABCD_50_FEASIBILITY.md");
        new AbcdCaseBuilder().build(
                DATASET, secondCases, secondSummary, secondReport, 50);

        assertArrayEquals(
                Files.readAllBytes(cases),
                Files.readAllBytes(secondCases),
                "case JSONL must be byte-stable across runs");
        assertArrayEquals(
                Files.readAllBytes(summary),
                Files.readAllBytes(secondSummary),
                "summary JSON must be byte-stable across runs");
        assertArrayEquals(
                Files.readAllBytes(report),
                Files.readAllBytes(secondReport),
                "feasibility report must be byte-stable across runs");
    }
}
