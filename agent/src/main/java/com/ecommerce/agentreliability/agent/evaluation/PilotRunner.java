package com.ecommerce.agentreliability.agent.evaluation;

import com.ecommerce.agentreliability.agent.agent.AgentOutcome;
import com.ecommerce.agentreliability.agent.agent.AgentRuntime;
import com.ecommerce.agentreliability.agent.workflow.SessionContext;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class PilotRunner {
    private static final DateTimeFormatter RUN_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                    .withZone(ZoneOffset.UTC);

    private final AgentRuntime runtime;
    private final PilotCaseLoader loader = new PilotCaseLoader();
    private final AgentEvaluator evaluator = new AgentEvaluator();

    public PilotRunner(AgentRuntime runtime) {
        this.runtime = runtime;
    }

    public Result run(Path casesPath, Path reportDirectory) throws Exception {
        List<PilotCase> cases = loader.load(casesPath);
        return run(cases, reportDirectory);
    }

    public Result run(
            List<PilotCase> cases,
            Path reportDirectory) throws Exception {
        List<CaseEvaluation> evaluations = new ArrayList<>();
        for (PilotCase testCase : cases) {
            SessionContext context = new SessionContext(
                    "pilot-" + testCase.caseId());
            AgentOutcome outcome = null;
            for (String userTurn : testCase.userTurns()) {
                outcome = runtime.runTurn(
                        testCase.caseId(),
                        testCase.accountId(),
                        userTurn,
                        context);
            }
            if (outcome == null) {
                throw new IllegalArgumentException(
                        "Pilot case has no user turns: " + testCase.caseId());
            }
            evaluations.add(evaluator.evaluate(testCase, outcome));
        }
        PilotMetrics metrics = PilotMetrics.calculate(evaluations);
        String runId = RUN_TIME.format(Instant.now());
        Path report = PilotReport.write(
                reportDirectory, runId, metrics, evaluations);
        return new Result(runId, metrics, evaluations, report);
    }

    public record Result(
            String runId,
            PilotMetrics metrics,
            List<CaseEvaluation> evaluations,
            Path report) {

        public Result {
            evaluations = List.copyOf(evaluations);
        }
    }
}
