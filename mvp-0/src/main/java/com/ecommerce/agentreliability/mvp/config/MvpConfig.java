package com.ecommerce.agentreliability.mvp.config;

import java.nio.file.Path;
import java.time.Duration;

public record MvpConfig(
        String baseUrl,
        String apiKey,
        String model,
        double temperature,
        Duration timeout,
        Path databasePath,
        Path fixturePath,
        Path traceDirectory,
        String defaultAccountId) {

    public static MvpConfig fromEnvironment() {
        return new MvpConfig(
                env("DEEPSEEK_BASE_URL", "https://api.deepseek.com"),
                env("DEEPSEEK_API_KEY", ""),
                env("DEEPSEEK_MODEL", "deepseek-chat"),
                Double.parseDouble(env("DEEPSEEK_TEMPERATURE", "0")),
                Duration.ofSeconds(Long.parseLong(env("DEEPSEEK_TIMEOUT_SECONDS", "90"))),
                Path.of(env("MVP_DATABASE_PATH", "var/mvp.db")),
                Path.of(env("MVP_FIXTURE_PATH", "fixtures/orders.json")),
                Path.of(env("MVP_TRACE_DIRECTORY", "var/traces")),
                env("MVP_ACCOUNT_ID", "account-a"));
    }

    public MvpConfig requireApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "DEEPSEEK_API_KEY is required for chat and live smoke");
        }
        return this;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
