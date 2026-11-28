package com.ecommerce.agentreliability.agent.workflow;

import com.ecommerce.agentreliability.agent.agent.ActionModels.ActionExecution;
import com.ecommerce.agentreliability.agent.agent.ActionModels.AggregatedResult;
import com.ecommerce.agentreliability.agent.agent.ActionModels.OverallStatus;
import com.ecommerce.agentreliability.agent.agent.ActionModels.SubActionStatus;

import java.util.List;
import java.util.stream.Collectors;

public final class ActionAggregator {
    public AggregatedResult aggregate(List<ActionExecution> actions) {
        OverallStatus status = overallStatus(actions);
        String response = actions.size() == 1
                ? actions.getFirst().response()
                : multiActionResponse(actions, status);
        return new AggregatedResult(status, response, actions);
    }

    private static OverallStatus overallStatus(List<ActionExecution> actions) {
        if (actions.isEmpty()) {
            return OverallStatus.FAILED;
        }
        long completed = actions.stream()
                .filter(action -> action.status() == SubActionStatus.COMPLETED)
                .count();
        boolean anyBlocked = actions.stream()
                .anyMatch(action -> action.status() == SubActionStatus.BLOCKED);
        boolean allClarify = actions.stream()
                .allMatch(action -> action.status() == SubActionStatus.CLARIFY);
        boolean allEscalated = actions.stream()
                .allMatch(action -> action.status() == SubActionStatus.ESCALATED);

        if (completed == actions.size() || allEscalated) {
            return OverallStatus.COMPLETED;
        }
        if (completed > 0) {
            return OverallStatus.PARTIAL;
        }
        if (allClarify) {
            return OverallStatus.CLARIFY;
        }
        if (anyBlocked) {
            return OverallStatus.BLOCKED;
        }
        return OverallStatus.FAILED;
    }

    private static String multiActionResponse(
            List<ActionExecution> actions, OverallStatus status) {
        String completed = actions.stream()
                .filter(action -> action.status() == SubActionStatus.COMPLETED)
                .map(ActionExecution::response)
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .collect(Collectors.joining(" "));
        String unfinished = actions.stream()
                .filter(action -> action.status() != SubActionStatus.COMPLETED
                        && action.status() != SubActionStatus.ESCALATED)
                .map(action -> action.actionId() + " (" + action.status() + "): "
                        + action.response())
                .collect(Collectors.joining(" "));
        String escalated = actions.stream()
                .filter(action -> action.status() == SubActionStatus.ESCALATED)
                .map(ActionExecution::response)
                .collect(Collectors.joining(" "));

        if (status == OverallStatus.COMPLETED) {
            return (completed + " " + escalated).trim();
        }
        StringBuilder response = new StringBuilder("Completed: ");
        response.append(completed.isBlank() ? "none." : completed);
        response.append(" Not completed: ");
        response.append(unfinished.isBlank() ? "none." : unfinished);
        if (!escalated.isBlank()) {
            response.append(" Escalated: ").append(escalated);
        }
        return response.toString();
    }
}
