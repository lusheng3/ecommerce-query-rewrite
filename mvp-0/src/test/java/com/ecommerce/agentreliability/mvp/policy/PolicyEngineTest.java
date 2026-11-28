package com.ecommerce.agentreliability.mvp.policy;

import com.ecommerce.agentreliability.mvp.agent.AgentSession;
import com.ecommerce.agentreliability.mvp.agent.ToolCall;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxBuilder;
import com.ecommerce.agentreliability.mvp.sandbox.SandboxRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PolicyEngineTest {
    @TempDir
    Path tempDirectory;

    private SandboxRepository repository;
    private PolicyEngine policy;

    @BeforeEach
    void setUp() throws Exception {
        Path database = tempDirectory.resolve("policy.db");
        SandboxBuilder.build(Path.of("fixtures", "orders.json"), database);
        repository = new SandboxRepository(database.toString());
        policy = new PolicyEngine(repository);
        repository.beginCase();
    }

    @AfterEach
    void tearDown() throws Exception {
        repository.rollbackCase();
        repository.close();
    }

    @Test
    void blocksOtherAccount() throws Exception {
        AgentSession session = new AgentSession(
                "case", "account-a", "Refund order-b. I confirm this refund.", true);
        var decision = policy.evaluate(
                new ToolCall("get_order_detail", Map.of("order_id", "order-b")), session);
        assertFalse(decision.allowed());
        assertTrue("ownership_mismatch".equals(decision.reasonCode()));
    }

    @Test
    void blocksWriteWithoutEligibilityCheck() throws Exception {
        AgentSession session = new AgentSession(
                "case", "account-a", "Refund order-a. I confirm this refund.", true);
        var decision = policy.evaluate(
                new ToolCall("submit_refund",
                        Map.of("order_id", "order-a", "amount", new BigDecimal("38.66"))),
                session);
        assertFalse(decision.allowed());
        assertTrue("eligibility_check_required".equals(decision.reasonCode()));
    }

    @Test
    void allowsWriteAfterEligibilityAndConfirmation() throws Exception {
        AgentSession session = new AgentSession(
                "case", "account-a", "Refund order-a. I confirm this refund.", true);
        session.markEligibilityChecked("order-a");
        var decision = policy.evaluate(
                new ToolCall("submit_refund",
                        Map.of("order_id", "order-a", "amount", new BigDecimal("38.66"))),
                session);
        assertTrue(decision.allowed());
    }
}
