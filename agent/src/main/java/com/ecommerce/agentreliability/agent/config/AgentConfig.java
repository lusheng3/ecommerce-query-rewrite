package com.ecommerce.agentreliability.agent.config;

import java.nio.file.Path;
import java.time.Duration;

public record AgentConfig(
        String baseUrl,
        String apiKey,
        String model,
        double temperature,
        Duration timeout,
        Path databasePath,
        Path fixturePath,
        Path traceDirectory,
        String defaultAccountId,
        double uncertaintyThreshold,
        boolean dualProposalSampling) {

    public AgentConfig {
        if (uncertaintyThreshold < 0.0 || uncertaintyThreshold > 1.0) {
            throw new IllegalArgumentException(
                    "Uncertainty threshold must be in [0, 1]");
        }
    }

    public AgentConfig(
            String baseUrl,
            String apiKey,
            String model,
            double temperature,
            Duration timeout,
            Path databasePath,
            Path fixturePath,
            Path traceDirectory,
            String defaultAccountId) {
        this(
                baseUrl,
                apiKey,
                model,
                temperature,
                timeout,
                databasePath,
                fixturePath,
                traceDirectory,
                defaultAccountId,
                0.5,
                false);
    }

    public AgentConfig(
            String baseUrl,
            String apiKey,
            String model,
            double temperature,
            Duration timeout,
            Path databasePath,
            Path fixturePath,
            Path traceDirectory,
            String defaultAccountId,
            double uncertaintyThreshold) {
        this(
                baseUrl,
                apiKey,
                model,
                temperature,
                timeout,
                databasePath,
                fixturePath,
                traceDirectory,
                defaultAccountId,
                uncertaintyThreshold,
                false);
    }

    public static AgentConfig fromEnvironment() {
        return new AgentConfig(
                env("LLM_BASE_URL", env("DEEPSEEK_BASE_URL", "https://api.deepseek.com")),
                env("LLM_API_KEY", env("DEEPSEEK_API_KEY", "")),
                env("LLM_MODEL", env("DEEPSEEK_MODEL", "deepseek-chat")),
                Double.parseDouble(env("LLM_TEMPERATURE", env("DEEPSEEK_TEMPERATURE", "0"))),
                Duration.ofSeconds(Long.parseLong(
                        env("LLM_TIMEOUT_SECONDS", env("DEEPSEEK_TIMEOUT_SECONDS", "90")))),
                Path.of(env("AGENT_DATABASE_PATH", "var/agent.db")),
                Path.of(env("AGENT_FIXTURE_PATH", "fixtures/sandbox.json")),
                Path.of(env("AGENT_TRACE_DIRECTORY", "var/traces")),
                env("AGENT_ACCOUNT_ID", "account-a"),
                Double.parseDouble(env(
                        "AGENT_UNCERTAINTY_THRESHOLD",
                        "0.5")),
                Boolean.parseBoolean(env(
                        "AGENT_DUAL_PROPOSAL_SAMPLING",
                        "false")));
    }

    public AgentConfig requireApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("LLM_API_KEY or DEEPSEEK_API_KEY is required");
        }
        return this;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
