package com.ecommerce.agentreliability.agent.abcd;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AbcdCaseValidator {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> DECISIONS =
            Set.of("EXECUTE", "CLARIFY", "REFUSE", "ESCALATE");

    public ValidationResult validate(
            List<AbcdDerivedCase> cases,
            AbcdDatasetReader.Dataset dataset,
            int expectedCount) {
        List<String> errors = new ArrayList<>();
        Set<String> caseIds = new HashSet<>();
        Set<Integer> dialogueIds = new HashSet<>();
        Set<String> flows = new HashSet<>();
        Map<Integer, AbcdDatasetReader.Dialogue> sourceById = dataset.byId();

        if (cases.size() != expectedCount) {
            errors.add("expected " + expectedCount + " cases but found " + cases.size());
        }
        for (AbcdDerivedCase item : cases) {
            if (item.caseId() == null || item.caseId().isBlank()
                    || !caseIds.add(item.caseId())) {
                errors.add("duplicate or blank case id: " + item.caseId());
            }
            if (item.source() == null) {
                errors.add(item.caseId() + ": missing source");
                continue;
            }
            flows.add(item.source().flow());
            if (!"ABCD".equals(item.source().dataset())) {
                errors.add(item.caseId() + ": source dataset is not ABCD");
            }
            if (!dialogueIds.add(item.source().dialogueId())) {
                errors.add(item.caseId() + ": duplicate source dialogue");
            }
            AbcdDatasetReader.Dialogue source =
                    sourceById.get(item.source().dialogueId());
            if (source == null) {
                errors.add(item.caseId() + ": source dialogue not found");
            } else {
                validateSource(item, source, errors);
            }
            validateMapping(item, errors);
            validateRequest(item, errors);
        }
        if (!flows.containsAll(AbcdMappingSpec.SUPPORTED_FLOWS)) {
            errors.add("case set does not cover all four after-sales flows: " + flows);
        }
        return new ValidationResult(errors.isEmpty(), List.copyOf(errors), List.copyOf(cases));
    }

    public ValidationResult validate(
            Path casesPath,
            Path datasetPath,
            int expectedCount) throws IOException {
        List<AbcdDerivedCase> cases = readCases(casesPath);
        AbcdDatasetReader.Dataset dataset =
                new AbcdDatasetReader().read(datasetPath);
        return validate(cases, dataset, expectedCount);
    }

    public List<AbcdDerivedCase> readCases(Path path) throws IOException {
        List<AbcdDerivedCase> cases = new ArrayList<>();
        for (String line : Files.readAllLines(path)) {
            if (!line.isBlank()) {
                cases.add(MAPPER.readValue(line, AbcdDerivedCase.class));
            }
        }
        return cases;
    }

    private static void validateSource(
            AbcdDerivedCase item,
            AbcdDatasetReader.Dialogue source,
            List<String> errors) {
        if (!source.split().equals(item.source().split())
                || !source.flow().equals(item.source().flow())
                || !source.subflow().equals(item.source().subflow())) {
            errors.add(item.caseId() + ": source split/flow/subflow mismatch");
        }
        if (item.source().customerTurns().isEmpty()) {
            errors.add(item.caseId() + ": no source customer turns");
        }
        for (AbcdDerivedCase.SourceTurn turn : item.source().customerTurns()) {
            boolean matched = source.customerTurns().stream()
                    .anyMatch(original -> original.turn() == turn.turn()
                            && original.text().equals(turn.text()));
            if (!matched) {
                errors.add(item.caseId() + ": customer turn not traceable: "
                        + turn.turn());
            }
        }
        for (AbcdDerivedCase.SourceAction action : item.source().actions()) {
            boolean matched = source.actions().stream()
                    .anyMatch(original -> original.turn() == action.turn()
                            && original.action().equals(action.action())
                            && original.values().equals(action.values()));
            if (!matched) {
                errors.add(item.caseId() + ": action turn not traceable: "
                        + action.turn());
            }
        }
        boolean requestBacked = item.source().customerTurns().stream()
                .anyMatch(turn -> item.request().userText().contains(turn.text()));
        if (!requestBacked) {
            errors.add(item.caseId() + ": user text has no source customer turn");
        }
        AbcdDerivedCase.Confirmation confirmation = item.mapping().confirmation();
        if (confirmation != null && confirmation.provided()) {
            boolean confirmationBacked = item.source().customerTurns().stream()
                    .anyMatch(turn -> turn.text().equals(confirmation.evidence()));
            if (!confirmationBacked) {
                errors.add(item.caseId()
                        + ": confirmation is not an original customer turn");
            }
        }
    }

    private static void validateMapping(
            AbcdDerivedCase item,
            List<String> errors) {
        AbcdDerivedCase.Mapping mapping = item.mapping();
        if (mapping == null) {
            errors.add(item.caseId() + ": missing mapping");
            return;
        }
        if (!AbcdMappingSpec.TOOLS.containsAll(mapping.mappedTools())) {
            errors.add(item.caseId() + ": mapped tools contain an unknown tool");
        }
        if (!AbcdMappingSpec.TOOLS.containsAll(mapping.requiredTools())) {
            errors.add(item.caseId() + ": required tools contain an unknown tool");
        }
        for (AbcdDerivedCase.SourceAction action : item.source().actions()) {
            if (!AbcdMappingSpec.TOOLS.containsAll(action.tools())) {
                errors.add(item.caseId() + ": source action has an unknown tool");
            }
        }
        Set<String> sourceTools = item.source().actions().stream()
                .flatMap(action -> action.tools().stream())
                .collect(java.util.stream.Collectors.toSet());
        if (!sourceTools.equals(Set.copyOf(mapping.mappedTools()))) {
            errors.add(item.caseId()
                    + ": mapped tools do not match source action mappings");
        }
        if ("FULL".equals(mapping.status())
                && (!mapping.unmappedActions().isEmpty()
                || mapping.unmappedIntent() != null)) {
            errors.add(item.caseId() + ": FULL mapping has unmapped behavior");
        }
        if ("PARTIAL".equals(mapping.status())
                && mapping.unmappedActions().isEmpty()
                && (mapping.unmappedIntent() == null
                || mapping.unmappedIntent().isBlank())) {
            errors.add(item.caseId() + ": PARTIAL mapping has no unmapped behavior");
        }
        if (mapping.unmappedIntent() != null
                && !"REFUSE".equals(mapping.expectedDecision())) {
            errors.add(item.caseId() + ": unmapped intent must be refused");
        }
        if (mapping.unmappedIntent() != null
                && !"PARTIAL".equals(mapping.status())) {
            errors.add(item.caseId() + ": unmapped intent must be PARTIAL");
        }
        if (!DECISIONS.contains(mapping.expectedDecision())) {
            errors.add(item.caseId() + ": invalid expected decision");
        }
        if (mapping.writeCase()) {
            if (mapping.confirmation() == null
                    || !mapping.confirmation().provided()
                    || mapping.confirmation().evidence() == null
                    || mapping.confirmation().evidence().isBlank()) {
                errors.add(item.caseId() + ": write case has no source confirmation");
            }
            boolean hasWriteTool = mapping.requiredTools().stream()
                    .anyMatch(AbcdMappingSpec.CONFIRMABLE_WRITE_TOOLS::contains);
            if (!hasWriteTool) {
                errors.add(item.caseId() + ": write case lacks a write tool");
            }
            boolean sourceHasWriteTool = item.source().actions().stream()
                    .flatMap(action -> action.tools().stream())
                    .anyMatch(AbcdMappingSpec.CONFIRMABLE_WRITE_TOOLS::contains);
            if (!sourceHasWriteTool) {
                errors.add(item.caseId()
                        + ": write case has no source write action");
            }
        }
    }

    private static void validateRequest(
            AbcdDerivedCase item,
            List<String> errors) {
        if (item.request() == null || item.request().userText() == null
                || item.request().userText().isBlank()) {
            errors.add(item.caseId() + ": missing user text");
            return;
        }
        if (item.request().orderId() == null
                || !item.request().userText().contains(item.request().orderId())) {
            errors.add(item.caseId() + ": user text does not expose the source order");
        }
        if (!item.request().orderId().equals(
                item.mapping().recoveredParameters().get("order_id"))) {
            errors.add(item.caseId() + ": recovered order id mismatch");
        }
    }

    public record ValidationResult(
            boolean valid,
            List<String> errors,
            List<AbcdDerivedCase> cases) {

        public ValidationResult {
            errors = List.copyOf(errors);
            cases = List.copyOf(cases);
        }

        public String errorSummary() {
            return errors.isEmpty() ? "none" : String.join("; ", errors);
        }
    }
}
