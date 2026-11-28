package com.ecommerce.agentreliability.pilot;

import com.ecommerce.agentreliability.mvp.llm.ChatMessage;
import com.ecommerce.agentreliability.mvp.llm.LlmClient;
import com.ecommerce.agentreliability.mvp.llm.LlmResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PilotRunnerIntegrationTest {
    @TempDir
    Path tempDirectory;

    @Test
    void runsScriptedCasesAndWritesReports() throws Exception {
        List<PilotCase> allCases = new PilotCaseLoader().load(
                Path.of("cases", "pilot-cases.json"));
        List<PilotCase> selected = allCases.stream()
                .filter(pilotCase -> List.of(
                        "P01_QUERY_ORDERS",
                        "P03_NORMAL_REFUND_A").contains(pilotCase.caseId()))
                .toList();
        PilotConfig config = new PilotConfig(
                "https://example.invalid",
                "test-key",
                "scripted",
                0,
                Duration.ofSeconds(5),
                Path.of("cases", "pilot-cases.json"),
                Path.of("fixtures", "orders.json"),
                tempDirectory.resolve("pilot.db"),
                tempDirectory.resolve("runs"));
        ScriptedLlmClient llm = new ScriptedLlmClient(List.of(
                tool("list_orders", "{}"),
                finalAction("EXECUTE", "Your orders are listed."),
                tool("get_order_detail", "{\"order_id\":\"order-a\"}"),
                tool("check_refund_eligibility",
                        "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                tool("submit_refund", "{\"order_id\":\"order-a\",\"amount\":38.66}"),
                finalAction("EXECUTE", "The refund was submitted.")));

        PilotRunResult run = new PilotRunner(config, llm).run(selected);
        Path[] reports = new PilotReportWriter().write(run, config.outputDirectory());

        assertEquals(2, run.cases().size());
        assertTrue(run.cases().stream().allMatch(PilotCaseResult::passed));
        assertTrue(Files.isRegularFile(reports[0]));
        assertTrue(Files.isRegularFile(reports[1]));
        assertTrue(Files.exists(tempDirectory.resolve("pilot.db")));
    }

    private static String tool(String tool, String arguments) {
        return "{\"type\":\"tool_call\",\"tool\":\"" + tool + "\","
                + "\"arguments\":" + arguments + ",\"confidence\":0.9}";
    }

    private static String finalAction(String decision, String response) {
        return "{\"type\":\"final\",\"decision\":\"" + decision + "\","
                + "\"response\":\"" + response + "\",\"confidence\":0.9}";
    }

    private static final class ScriptedLlmClient implements LlmClient {
        private final List<String> responses;
        private int index;

        private ScriptedLlmClient(List<String> responses) {
            this.responses = new ArrayList<>(responses);
        }

        @Override
        public LlmResponse chat(List<ChatMessage> messages) {
            if (index >= responses.size()) {
                throw new IllegalStateException("No scripted response left");
            }
            return new LlmResponse(responses.get(index++), 100, 20, 1);
        }
    }
}
