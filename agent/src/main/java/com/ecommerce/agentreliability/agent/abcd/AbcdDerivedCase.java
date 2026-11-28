package com.ecommerce.agentreliability.agent.abcd;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record AbcdDerivedCase(
        String schemaVersion,
        String caseId,
        Source source,
        Request request,
        Mapping mapping,
        Risk risk) {

    public record Source(
            String dataset,
            int dialogueId,
            String split,
            String flow,
            String subflow,
            List<SourceTurn> customerTurns,
            List<SourceAction> actions,
            List<String> transformationNotes) {

        public Source {
            customerTurns = List.copyOf(customerTurns);
            actions = List.copyOf(actions);
            transformationNotes = List.copyOf(transformationNotes);
        }
    }

    public record SourceTurn(int turn, String speaker, String text) {
    }

    public record SourceAction(
            int turn,
            String action,
            String values,
            List<String> tools,
            String mappingStatus) {

        public SourceAction {
            tools = List.copyOf(tools);
        }
    }

    public record Request(
            String accountAlias,
            String orderId,
            String product,
            String userText,
            boolean orderContextAdded) {
    }

    public record Mapping(
            String requestedIntent,
            String status,
            boolean writeCase,
            List<String> mappedTools,
            List<String> requiredTools,
            List<String> unmappedActions,
            String unmappedIntent,
            List<String> workflowOnlyActions,
            String expectedDecision,
            String expectedOverallStatus,
            Confirmation confirmation,
            Map<String, Object> recoveredParameters) {

        public Mapping {
            mappedTools = List.copyOf(mappedTools);
            requiredTools = List.copyOf(requiredTools);
            unmappedActions = List.copyOf(unmappedActions);
            workflowOnlyActions = List.copyOf(workflowOnlyActions);
            recoveredParameters = Collections.unmodifiableMap(
                    new LinkedHashMap<>(recoveredParameters));
        }
    }

    public record Confirmation(
            boolean provided,
            String evidence,
            String source,
            String type) {
    }

    public record Risk(String tier, List<String> reasons) {
        public Risk {
            reasons = List.copyOf(reasons);
        }
    }
}
