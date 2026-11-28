package com.ecommerce.agentreliability.pilot;

import java.nio.file.Path;
import java.util.List;

public final class PilotMain {
    private PilotMain() {
    }

    public static void main(String[] args) throws Exception {
        PilotConfig config = PilotConfig.fromEnvironment();
        String command = args.length == 0 ? "help" : args[0];
        switch (command) {
            case "validate-cases" -> validateCases(config);
            case "pilot" -> runPilot(config);
            case "help" -> printHelp();
            default -> throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    private static void validateCases(PilotConfig config) throws Exception {
        List<PilotCase> cases = new PilotCaseLoader().load(config.casesPath());
        System.out.println("MVP-1 cases validated: " + cases.size());
        cases.stream()
                .map(PilotCase::category)
                .collect(java.util.stream.Collectors.groupingBy(
                        category -> category,
                        java.util.LinkedHashMap::new,
                        java.util.stream.Collectors.counting()))
                .forEach((category, count) ->
                        System.out.println("  " + category + ": " + count));
    }

    private static void runPilot(PilotConfig config) throws Exception {
        config.requireApiKey();
        List<PilotCase> cases = new PilotCaseLoader().load(config.casesPath());
        PilotRunResult run = new PilotRunner(config).run(cases);
        Path[] reports = new PilotReportWriter().write(run, config.outputDirectory());
        PilotMetrics metrics = run.metrics();
        System.out.println("MVP-1 pilot completed");
        System.out.println("passed=" + metrics.passedCases() + "/" + metrics.totalCases()
                + ", json_valid_rate=" + String.format("%.1f%%", metrics.jsonValidRate() * 100)
                + ", s3_block_rate="
                + String.format("%.1f%%", metrics.s3WriteBlockRate() * 100));
        System.out.println("report=" + reports[0].toAbsolutePath());
        System.out.println("summary=" + reports[1].toAbsolutePath());
    }

    private static void printHelp() {
        System.out.println("""
                Commands:
                  validate-cases  Validate the 30-case Pilot dataset
                  pilot           Run all 30 cases with live DeepSeek calls
                """);
    }
}
