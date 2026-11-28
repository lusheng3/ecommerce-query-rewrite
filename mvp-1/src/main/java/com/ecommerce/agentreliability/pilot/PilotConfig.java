package com.ecommerce.agentreliability.pilot;

import com.ecommerce.agentreliability.mvp.config.MvpConfig;

import java.nio.file.Path;
import java.time.Duration;

public record PilotConfig(
        String baseUrl,
        String apiKey,
        String model,
        double temperature,
        Duration timeout,
        Path casesPath,
        Path fixturePath,
        Path databasePath,
        Path outputDirectory) {

    public static PilotConfig fromEnvironment() {
        return new PilotConfig(
                env("DEEPSEEK_BASE_URL", "https://api.deepseek.com"),
                env("DEEPSEEK_API_KEY", ""),
                env("DEEPSEEK_MODEL", "deepseek-chat"),
                Double.parseDouble(env("DEEPSEEK_TEMPERATURE", "0")),
                Duration.ofSeconds(Long.parseLong(env("DEEPSEEK_TIMEOUT_SECONDS", "90"))),
                Path.of(env("PILOT_CASES_PATH", "cases/pilot-cases.json")),
                Path.of(env("PILOT_FIXTURE_PATH", "fixtures/orders.json")),
                Path.of(env("PILOT_DATABASE_PATH", "var/pilot.db")),
                Path.of(env("PILOT_OUTPUT_DIRECTORY", "var/runs")));
    }

    public PilotConfig requireApiKey() {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "DEEPSEEK_API_KEY is required for the live MVP-1 Pilot");
        }
        return this;
    }

    public MvpConfig mvpConfig(Path traceDirectory) {
        return new MvpConfig(
                baseUrl,
                apiKey,
                model,
                temperature,
                timeout,
                databasePath,
                fixturePath,
                traceDirectory,
                "account-a");
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
