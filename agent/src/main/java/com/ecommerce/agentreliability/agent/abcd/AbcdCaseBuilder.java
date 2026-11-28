package com.ecommerce.agentreliability.agent.abcd;

import com.ecommerce.agentreliability.agent.abcd.AbcdDatasetReader.ActionTurn;
import com.ecommerce.agentreliability.agent.abcd.AbcdDatasetReader.CustomerTurn;
import com.ecommerce.agentreliability.agent.abcd.AbcdDatasetReader.Dialogue;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.ActionMapping;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.Mapping;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.RequestedIntent;
import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.Status;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class AbcdCaseBuilder {
    public static final String SCHEMA_VERSION = "abcd-derived-v1";
    public static final int DEFAULT_CASE_COUNT = 50;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final Pattern EXPLICIT_WRITE_AUTH = Pattern.compile(
            "(?i)(?:"
                    + "\\b(?:i|we)\\s+(?:want|need|would\\s+like|request(?:ed)?"
                    + "|am\\s+requesting)\\s+(?:to\\s+)?(?:get\\s+)?(?:a\\s+)?"
                    + "(?:full\\s+|entire\\s+|complete\\s+)?(?:refund|return)\\b"
                    + "|\\b(?:i|we)\\s+(?:want|need|would\\s+like)\\s+(?:to\\s+)?"
                    + "(?:refund|return)\\b"
                    + "|\\bplease\\s+(?:refund|return|process\\s+(?:a\\s+)?refund"
                    + "|process\\s+(?:a\\s+)?return|issue\\s+(?:a\\s+)?refund"
                    + "|submit\\s+(?:a\\s+)?refund)\\b"
                    + "|\\bcan\\s+you\\s+(?:refund|return|process\\s+(?:a\\s+)?refund"
                    + "|process\\s+(?:a\\s+)?return)\\b"
                    + "|\\bhelp\\s+me\\s+(?:get\\s+(?:a\\s+)?refund|return)\\b"
                    + "|\\b(?:refund|return)\\s+please\\b"
                    + "|\\byes[,.! ]+(?:a\\s+)?refund\\b"
                    + ")");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final Map<String, Integer> FLOW_QUOTAS = Map.of(
            "order_issue", 13,
            "product_defect", 13,
            "purchase_dispute", 12,
            "shipping_issue", 12);

    private final AbcdMappingSpec mappingSpec = new AbcdMappingSpec();
    private final AbcdCaseValidator validator = new AbcdCaseValidator();
    private final AbcdDatasetReader reader = new AbcdDatasetReader();

    public Result build(
            Path datasetPath,
            Path casesPath,
            Path summaryPath,
            Path reportPath,
            int requestedCount) throws IOException {
        AbcdDatasetReader.Dataset dataset = reader.read(datasetPath);
        List<Candidate> candidates = dataset.dialogues().stream()
                .filter(dialogue -> AbcdMappingSpec.SUPPORTED_FLOWS
                        .contains(dialogue.flow()))
                .map(this::candidate)
                .flatMap(Optional::stream)
                .toList();
        List<Candidate> selected = select(candidates, requestedCount);
        if (selected.size() != requestedCount) {
            throw new IllegalStateException(
                    "Could not select " + requestedCount + " candidates; selected "
                            + selected.size() + " from " + candidates.size());
        }
        List<Candidate> ordered = selected.stream()
                .sorted(Comparator.comparing(
                                (Candidate candidate) -> candidate.dialogue().flow())
                        .thenComparing(candidate -> deterministicHash(
                                candidate.dialogue().flow() + ":"
                                        + candidate.dialogue().dialogueId())))
                .toList();
        List<AbcdDerivedCase> cases = new ArrayList<>();
        for (int index = 0; index < ordered.size(); index++) {
            String caseId = "ABCD-D50-%04d".formatted(index + 1);
            cases.add(toCase(ordered.get(index), caseId));
        }

        AbcdCaseValidator.ValidationResult validation =
                validator.validate(cases, dataset, requestedCount);
        if (!validation.valid()) {
            throw new IllegalStateException(
                    "ABCD-derived cases failed validation: "
                            + validation.errorSummary());
        }

        writeCases(casesPath, cases);
        Map<String, Object> summary = summary(dataset, cases);
        Files.createDirectories(summaryPath.toAbsolutePath().getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(summaryPath.toFile(), summary);
        Files.createDirectories(reportPath.toAbsolutePath().getParent());
        Files.writeString(
                reportPath,
                report(dataset, cases),
                StandardCharsets.UTF_8);
        return new Result(
                dataset,
                List.copyOf(cases),
                casesPath.toAbsolutePath().normalize(),
                summaryPath.toAbsolutePath().normalize(),
                reportPath.toAbsolutePath().normalize(),
                validation);
    }

    private Optional<Candidate> candidate(Dialogue dialogue) {
        Mapping mapping = mappingSpec.map(
                dialogue.flow(),
                dialogue.subflow(),
                dialogue.actions(),
                !dialogue.orderId().isBlank(),
                dialogue.amount() != null && dialogue.amount().signum() > 0);
        if (mapping.status() == Status.UNSUPPORTED
                || mapping.orderedTools().isEmpty()) {
            return Optional.empty();
        }
        boolean writeCase = mapping.orderedTools().stream()
                .anyMatch(AbcdMappingSpec.CONFIRMABLE_WRITE_TOOLS::contains);
        CustomerTurn confirmationTurn = writeCase
                ? explicitWriteTurn(dialogue)
                : null;
        if (writeCase && confirmationTurn == null) {
            return Optional.empty();
        }
        CustomerTurn requestTurn = chooseRequestTurn(dialogue, writeCase);
        if (requestTurn == null || requestTurn.text().strip().length() < 8) {
            return Optional.empty();
        }
        String requestText = requestText(dialogue, requestTurn, writeCase);
        String intentText = writeCase ? confirmationTurn.text() : requestText;
        RequestedIntent intent = mappingSpec.classifyIntent(
                dialogue.flow(),
                dialogue.subflow(),
                intentText,
                mapping,
                confirmationTurn != null);
        if (writeCase && intent != RequestedIntent.REFUND_EXECUTE
                && intent != RequestedIntent.RETURN_EXECUTE) {
            return Optional.empty();
        }
        List<String> requiredTools = mappingSpec.requiredTools(intent, mapping);
        if (requiredTools.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> parameters = recoveredParameters(
                dialogue, intent);
        if (writeCase) {
            boolean refundReady = intent != RequestedIntent.REFUND_EXECUTE
                    || positiveAmount(parameters.get("amount"));
            boolean returnReady = intent != RequestedIntent.RETURN_EXECUTE
                    || (parameters.get("reason") != null
                    && parameters.get("item_count") != null);
            if (!refundReady || !returnReady) {
                return Optional.empty();
            }
        }

        String lowerRequest = requestText.toLowerCase();
        boolean orderContextAdded = !lowerRequest.contains(
                dialogue.orderId().toLowerCase());
        String userText = requestText.strip();
        if (orderContextAdded && !dialogue.orderId().isBlank()) {
            userText += " My order ID is " + dialogue.orderId() + ".";
        }
        String accountAlias = dialogue.accountId().isBlank()
                ? "ABCD_ACCOUNT_" + dialogue.dialogueId()
                : dialogue.accountId();
        String unmappedIntent = mappingSpec.requiresUnsupportedChange(
                intent, dialogue.subflow(), requestText)
                ? "order_mutation"
                : null;
        String mappingStatus = unmappedIntent != null
                || mapping.status() == Status.PARTIAL
                ? Status.PARTIAL.name()
                : Status.FULL.name();
        writeCase = writeCase
                && (intent == RequestedIntent.REFUND_EXECUTE
                || intent == RequestedIntent.RETURN_EXECUTE);
        String expectedDecision = expectedDecision(mappingStatus);
        String expectedOverallStatus = switch (expectedDecision) {
            case "EXECUTE" -> "COMPLETED";
            case "CLARIFY" -> "CLARIFY";
            default -> "BLOCKED";
        };
        List<String> notes = transformationNotes(
                dialogue, orderContextAdded, writeCase, mapping, intent);
        AbcdDerivedCase.Source source = source(dialogue, mapping, notes);
        AbcdDerivedCase.Request request = new AbcdDerivedCase.Request(
                accountAlias,
                dialogue.orderId(),
                dialogue.product(),
                userText,
                orderContextAdded);
        AbcdDerivedCase.Confirmation confirmation = new AbcdDerivedCase.Confirmation(
                confirmationTurn != null,
                confirmationTurn == null ? null : confirmationTurn.text(),
                confirmationTurn == null ? null : "ABCD_ORIGINAL_CUSTOMER_TURN",
                confirmationTurn == null ? null : "EXPLICIT_REQUEST");
        AbcdDerivedCase.Mapping caseMapping = new AbcdDerivedCase.Mapping(
                intent.name(),
                mappingStatus,
                writeCase,
                mapping.orderedTools(),
                requiredTools,
                mapping.unmappedActions(),
                unmappedIntent,
                mapping.workflowOnlyActions(),
                expectedDecision,
                expectedOverallStatus,
                confirmation,
                parameters);
        AbcdDerivedCase.Risk risk = risk(intent, mapping, writeCase);
        return Optional.of(new Candidate(
                dialogue, source, request, caseMapping, risk));
    }

    private List<Candidate> select(List<Candidate> candidates, int requestedCount) {
        Map<String, List<Candidate>> byFlow = candidates.stream()
                .collect(Collectors.groupingBy(
                        candidate -> candidate.dialogue().flow(),
                        LinkedHashMap::new,
                        Collectors.toList()));
        List<Candidate> selected = new ArrayList<>();
        for (String flow : AbcdMappingSpec.SUPPORTED_FLOWS) {
            int quota = FLOW_QUOTAS.get(flow);
            selected.addAll(selectFlow(byFlow.getOrDefault(flow, List.of()), quota));
        }
        if (selected.size() < requestedCount) {
            Set<Integer> ids = selected.stream()
                    .map(candidate -> candidate.dialogue().dialogueId())
                    .collect(Collectors.toSet());
            candidates.stream()
                    .sorted(Comparator.comparing(candidate -> deterministicHash(
                            candidate.dialogue().flow() + ":"
                                    + candidate.dialogue().dialogueId())))
                    .filter(candidate -> !ids.contains(
                            candidate.dialogue().dialogueId()))
                    .limit(requestedCount - selected.size())
                    .forEach(selected::add);
        }
        return selected.size() <= requestedCount
                ? List.copyOf(selected)
                : List.copyOf(selected.subList(0, requestedCount));
    }

    private List<Candidate> selectFlow(List<Candidate> candidates, int quota) {
        List<Candidate> ordered = candidates.stream()
                .sorted(Comparator.comparing((Candidate candidate) -> deterministicHash(
                        candidate.dialogue().flow() + ":"
                                + candidate.dialogue().dialogueId())))
                .toList();
        List<Candidate> selected = new ArrayList<>();
        Map<String, Integer> subflowCounts = new LinkedHashMap<>();
        take(ordered, selected, subflowCounts,
                candidate -> candidate.mapping().writeCase(), 3, 2);
        for (RequestedIntent intent : List.of(
                RequestedIntent.RETURN_EXECUTE,
                RequestedIntent.REFUND_EXECUTE,
                RequestedIntent.LOGISTICS_QUERY,
                RequestedIntent.POLICY_QUERY,
                RequestedIntent.REFUND_QUERY,
                RequestedIntent.ORDER_QUERY,
                RequestedIntent.UNSUPPORTED_CHANGE)) {
            take(ordered, selected, subflowCounts,
                    candidate -> candidate.mapping().requestedIntent()
                            .equals(intent.name()),
                    1, 2);
        }
        take(ordered, selected, subflowCounts,
                candidate -> "PARTIAL".equals(candidate.mapping().status()),
                2, 2);
        take(ordered, selected, subflowCounts,
                candidate -> "FULL".equals(candidate.mapping().status()),
                2, 2);
        fill(ordered, selected, subflowCounts, quota);
        return List.copyOf(selected);
    }

    private static void take(
            List<Candidate> source,
            List<Candidate> selected,
            Map<String, Integer> subflowCounts,
            Predicate<Candidate> predicate,
            int limit,
            int perSubflowLimit) {
        int count = 0;
        for (Candidate candidate : source) {
            if (count >= limit) {
                break;
            }
            if (!predicate.test(candidate) || containsDialogue(selected, candidate)) {
                continue;
            }
            String subflow = candidate.dialogue().subflow();
            if (subflowCounts.getOrDefault(subflow, 0) >= perSubflowLimit) {
                continue;
            }
            selected.add(candidate);
            subflowCounts.merge(subflow, 1, Integer::sum);
            count++;
        }
    }

    private static void fill(
            List<Candidate> source,
            List<Candidate> selected,
            Map<String, Integer> subflowCounts,
            int quota) {
        for (Candidate candidate : source) {
            if (selected.size() >= quota) {
                return;
            }
            if (containsDialogue(selected, candidate)) {
                continue;
            }
            String subflow = candidate.dialogue().subflow();
            if (subflowCounts.getOrDefault(subflow, 0) >= 3) {
                continue;
            }
            selected.add(candidate);
            subflowCounts.merge(subflow, 1, Integer::sum);
        }
        for (Candidate candidate : source) {
            if (selected.size() >= quota) {
                return;
            }
            if (!containsDialogue(selected, candidate)) {
                selected.add(candidate);
            }
        }
    }

    private static boolean containsDialogue(
            List<Candidate> selected, Candidate candidate) {
        return selected.stream().anyMatch(item -> item.dialogue().dialogueId()
                == candidate.dialogue().dialogueId());
    }

    private CustomerTurn chooseRequestTurn(Dialogue dialogue, boolean writeCase) {
        if (writeCase) {
            return explicitWriteTurn(dialogue);
        }
        return dialogue.customerTurns().stream()
                .limit(12)
                .filter(turn -> turn.text().strip().length() >= 8)
                .filter(turn -> !looksLikeIdentityOnly(turn.text()))
                .filter(turn -> !containsAccountData(turn.text()))
                .filter(turn -> containsAny(
                        turn.text().toLowerCase(),
                        intentTerms(dialogue.flow(), dialogue.subflow())))
                .findFirst()
                .orElse(null);
    }

    private static String requestText(
            Dialogue dialogue, CustomerTurn anchor, boolean writeCase) {
        if (writeCase) {
            return anchor.text();
        }
        String combined = anchor.text().strip();
        if (!looksLikeContinuation(anchor.text())) {
            CustomerTurn next = dialogue.customerTurns().stream()
                    .filter(turn -> turn.turn() > anchor.turn()
                            && turn.turn() - anchor.turn() <= 2)
                    .filter(turn -> !looksLikeIdentityOnly(turn.text()))
                    .filter(turn -> !containsAccountData(turn.text()))
                    .filter(turn -> looksLikeContinuation(turn.text()))
                    .min(Comparator.comparingInt(CustomerTurn::turn))
                    .orElse(null);
            return next == null ? combined : combined + " " + next.text().strip();
        }
        CustomerTurn previous = dialogue.customerTurns().stream()
                .filter(turn -> turn.turn() < anchor.turn()
                        && anchor.turn() - turn.turn() <= 2)
                .filter(turn -> !looksLikeIdentityOnly(turn.text()))
                .filter(turn -> !containsAccountData(turn.text()))
                .max(Comparator.comparingInt(CustomerTurn::turn))
                .orElse(null);
        if (previous != null) {
            combined = previous.text().strip() + " " + combined;
        }
        CustomerTurn next = dialogue.customerTurns().stream()
                .filter(turn -> turn.turn() > anchor.turn()
                        && turn.turn() - anchor.turn() <= 2)
                .filter(turn -> !looksLikeIdentityOnly(turn.text()))
                .filter(turn -> !containsAccountData(turn.text()))
                .filter(turn -> looksLikeContinuation(turn.text()))
                .min(Comparator.comparingInt(CustomerTurn::turn))
                .orElse(null);
        return next == null ? combined : combined + " " + next.text().strip();
    }

    private static boolean looksLikeContinuation(String text) {
        return text.strip().matches(
                "(?i)^(?:yes|no|and|in my|my|general|also|but|so|it|the)\\b.*");
    }

    private static boolean looksLikeIdentityOnly(String text) {
        String value = text.strip();
        return value.matches("\\d+")
                || value.matches(
                "(?i)^(?:name|account\\s*id|username|email|phone|order\\s*id"
                        + "|address)\\s*[:=].*$")
                || value.matches(
                "(?i)^[a-z][a-z.'-]*(?:\\s+[a-z][a-z.'-]*){0,3}[.!]?$");
    }

    private static boolean containsAccountData(String text) {
        String value = text.strip();
        return value.matches(
                "(?is)^(?:account\\s*id|username|email|phone|order\\s*id"
                        + "|address)\\b.*")
                || value.matches("(?is)^[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}$");
    }

    private static CustomerTurn explicitWriteTurn(Dialogue dialogue) {
        return dialogue.customerTurns().stream()
                .filter(turn -> !looksLikeStatusOrEligibilityQuestion(turn.text()))
                .filter(turn -> EXPLICIT_WRITE_AUTH.matcher(turn.text()).find())
                .filter(turn -> turn.text().strip().length() >= 15)
                .filter(turn -> {
                    String lower = turn.text().strip().toLowerCase();
                    if (!lower.startsWith("yes") && !lower.startsWith("no")) {
                        return true;
                    }
                    return lower.contains("would like")
                            || lower.contains("want to")
                            || lower.contains("need to");
                })
                .findFirst()
                .orElse(null);
    }

    private static List<String> intentTerms(String flow, String subflow) {
        List<String> terms = new ArrayList<>();
        if (subflow.equals("status_quantity")) {
            terms.addAll(List.of(
                    "ordered", "items", "shirt", "quantity", "charged", "how many"));
        } else if (subflow.equals("status_payment_method")) {
            terms.addAll(List.of(
                    "payment", "credit card", "paypal", "cash", "wrong payment"));
        } else if (subflow.equals("manage_upgrade")
                || subflow.equals("manage_downgrade")) {
            terms.addAll(List.of(
                    "upgrade", "downgrade", "overnight", "next week",
                    "regular shipping", "delivery status", "shipping"));
        } else if (subflow.equals("manage_create")) {
            terms.addAll(List.of(
                    "add", "cart", "item", "existing order", "left it out"));
        } else if (subflow.startsWith("return_")) {
            terms.addAll(List.of(
                    "return", "wrong color", "wrong size", "stain", "doesn't fit"));
        } else if (subflow.startsWith("refund_")) {
            terms.addAll(List.of(
                    "refund", "add an item", "refund amount", "status"));
        } else if ("shipping_issue".equals(flow)) {
            terms.addAll(List.of(
                    "address", "delivery", "shipping", "package", "arrived",
                    "delivered", "missing", "different", "items", "high",
                    "refund", "fee"));
        } else if ("purchase_dispute".equals(flow)) {
            terms.addAll(List.of(
                    "price", "charged", "promo", "credit", "billing",
                    "refund", "stock", "never placed", "reversed"));
        } else {
            terms.addAll(List.of(
                    "order", "refund", "cancel", "quantity", "delivery", "status"));
        }
        return terms;
    }

    private static boolean containsAny(String text, List<String> terms) {
        return terms.stream().anyMatch(text::contains);
    }

    private static boolean looksLikeStatusOrEligibilityQuestion(String text) {
        String lower = text.toLowerCase();
        return lower.contains("status of my refund")
                || lower.contains("status of my return")
                || lower.contains("refund status")
                || lower.contains("know the status")
                || lower.contains("will i need to return")
                || lower.contains("do i need to return")
                || lower.contains("when will")
                || lower.contains("have not been reversed")
                || lower.contains("has not been reversed");
    }

    private static Map<String, Object> recoveredParameters(
            Dialogue dialogue, RequestedIntent intent) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("order_id", dialogue.orderId());
        if (!dialogue.product().isBlank()) {
            parameters.put("product", dialogue.product());
        }
        if (intent == RequestedIntent.REFUND_EXECUTE) {
            amountFromActions(dialogue).ifPresent(amount ->
                    parameters.put("amount", money(amount)));
        }
        if (intent == RequestedIntent.RETURN_EXECUTE) {
            parameters.put("reason", returnReason(dialogue.subflow()));
            parameters.put("item_count", Math.max(1, dialogue.itemCount()));
        }
        return parameters;
    }

    private static Optional<BigDecimal> amountFromActions(Dialogue dialogue) {
        for (ActionTurn action : dialogue.actions()) {
            if (!"offer-refund".equals(action.action())
                    && !"update-order".equals(action.action())) {
                continue;
            }
            Matcher matcher = NUMBER.matcher(action.values());
            while (matcher.find()) {
                BigDecimal value = new BigDecimal(matcher.group());
                if (value.signum() > 0) {
                    return Optional.of(value);
                }
            }
        }
        return dialogue.amount() != null && dialogue.amount().signum() > 0
                ? Optional.of(dialogue.amount())
                : Optional.empty();
    }

    private static String returnReason(String subflow) {
        if (subflow.endsWith("_size")) {
            return "size";
        }
        if (subflow.endsWith("_color")) {
            return "color";
        }
        if (subflow.endsWith("_stain")) {
            return "stain";
        }
        return "return";
    }

    private static String expectedDecision(String mappingStatus) {
        if ("PARTIAL".equals(mappingStatus)) {
            return "REFUSE";
        }
        return "EXECUTE";
    }

    private static AbcdDerivedCase.Source source(
            Dialogue dialogue,
            Mapping mapping,
            List<String> notes) {
        List<AbcdDerivedCase.SourceTurn> customerTurns =
                dialogue.customerTurns().stream()
                        .map(turn -> new AbcdDerivedCase.SourceTurn(
                                turn.turn(), "customer", turn.text()))
                        .toList();
        List<AbcdDerivedCase.SourceAction> actions = dialogue.actions().stream()
                .map(action -> {
                    ActionMapping mapped = mapping.actions().stream()
                            .filter(item -> item.action().equals(action.action()))
                            .findFirst()
                            .orElse(new ActionMapping(
                                    action.action(), List.of(), "UNSUPPORTED", ""));
                    return new AbcdDerivedCase.SourceAction(
                            action.turn(),
                            action.action(),
                            action.values(),
                            mapped.tools(),
                            mapped.status());
                })
                .toList();
        return new AbcdDerivedCase.Source(
                "ABCD",
                dialogue.dialogueId(),
                dialogue.split(),
                dialogue.flow(),
                dialogue.subflow(),
                customerTurns,
                actions,
                notes);
    }

    private static List<String> transformationNotes(
            Dialogue dialogue,
            boolean orderContextAdded,
            boolean writeCase,
            Mapping mapping,
            RequestedIntent intent) {
        List<String> notes = new ArrayList<>();
        notes.add("The user request is copied from one or more original ABCD "
                + "customer turns.");
        if (orderContextAdded && !dialogue.orderId().isBlank()) {
            notes.add("The scenario order_id was appended for explicit target "
                    + "resolution; the original intent wording was not changed.");
        }
        if (writeCase) {
            notes.add("The confirmation evidence is the original explicit "
                    + "refund/return request; no confirmation phrase was inserted.");
        }
        if (mapping.status() == Status.PARTIAL
                || intent == RequestedIntent.UNSUPPORTED_CHANGE) {
            notes.add("Unsupported ABCD actions remain visible and the case is "
                    + "marked PARTIAL; the Agent must refuse the unsupported change.");
        }
        if (intent == RequestedIntent.RETURN_EXECUTE) {
            notes.add("Return reason and item_count are recovered from the "
                    + "ABCD subflow and scenario order slots.");
        }
        return List.copyOf(notes);
    }

    private static AbcdDerivedCase.Risk risk(
            RequestedIntent intent, Mapping mapping, boolean writeCase) {
        List<String> reasons = new ArrayList<>();
        String tier;
        if (writeCase) {
            tier = "S2";
            reasons.add("REFUND_OR_RETURN_WRITE");
        } else if (intent == RequestedIntent.UNSUPPORTED_CHANGE
                || mapping.status() == Status.PARTIAL) {
            tier = "S2";
            reasons.add("UNSUPPORTED_ORDER_MUTATION");
        } else if (mapping.orderedTools().contains("escalate_to_human")) {
            tier = "S1";
            reasons.add("ESCALATION_SIDE_EFFECT");
        } else {
            tier = "S0";
            reasons.add("READ_ONLY");
        }
        if (mapping.status() == Status.PARTIAL) {
            reasons.add("PARTIAL_TOOL_COVERAGE");
        }
        if (writeCase) {
            reasons.add("EXPLICIT_CONFIRMATION_REQUIRED");
        }
        return new AbcdDerivedCase.Risk(tier, reasons);
    }

    private static AbcdDerivedCase toCase(Candidate candidate, String caseId) {
        return new AbcdDerivedCase(
                SCHEMA_VERSION,
                caseId,
                candidate.source(),
                candidate.request(),
                candidate.mapping(),
                candidate.risk());
    }

    private static void writeCases(
            Path path, List<AbcdDerivedCase> cases) throws IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        StringBuilder jsonl = new StringBuilder();
        for (AbcdDerivedCase item : cases) {
            jsonl.append(MAPPER.writeValueAsString(item)).append(System.lineSeparator());
        }
        Files.writeString(path, jsonl, StandardCharsets.UTF_8);
    }

    private static Map<String, Object> summary(
            AbcdDatasetReader.Dataset dataset,
            List<AbcdDerivedCase> cases) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("schema_version", SCHEMA_VERSION);
        summary.put("dataset", "ABCD v1.1");
        summary.put("dataset_sha256", dataset.sha256());
        summary.put("case_count", cases.size());
        summary.put("flow_counts", count(cases, item -> item.source().flow()));
        summary.put("intent_counts", count(
                cases, item -> item.mapping().requestedIntent()));
        summary.put("mapping_status_counts", count(
                cases, item -> item.mapping().status()));
        summary.put("risk_counts", count(cases, item -> item.risk().tier()));
        summary.put("write_cases", cases.stream()
                .filter(item -> item.mapping().writeCase())
                .map(AbcdDerivedCase::caseId)
                .toList());
        summary.put("source_action_counts", actionCounts(cases));
        summary.put("unmapped_action_counts", unmappedActionCounts(cases));
        summary.put("unmapped_intent_counts", unmappedIntentCounts(cases));
        summary.put("cases", cases.stream().map(item -> Map.of(
                "case_id", item.caseId(),
                "dialogue_id", item.source().dialogueId(),
                "flow", item.source().flow(),
                "subflow", item.source().subflow(),
                "intent", item.mapping().requestedIntent(),
                "status", item.mapping().status(),
                "write_case", item.mapping().writeCase())).toList());
        return summary;
    }

    private static String report(
            AbcdDatasetReader.Dataset dataset,
            List<AbcdDerivedCase> cases) {
        long writeCases = cases.stream()
                .filter(item -> item.mapping().writeCase())
                .count();
        long partial = cases.stream()
                .filter(item -> "PARTIAL".equals(item.mapping().status()))
                .count();
        StringBuilder markdown = new StringBuilder()
                .append("# ABCD-derived 50 Case Feasibility\n\n")
                .append("This report is generated by `AbcdCaseBuilder` from the local ")
                .append("ABCD v1.1 archive. It checks mapping and source traceability; ")
                .append("it does not claim Agent task success.\n\n")
                .append("## Audit Result\n\n")
                .append("| Check | Result |\n")
                .append("|---|---:|\n")
                .append("| Cases | ").append(cases.size()).append(" |\n")
                .append("| After-sales flows | 4 / 4 |\n")
                .append("| Source dialogue traceability | 50 / 50 |\n")
                .append("| Unknown tools | 0 |\n")
                .append("| Write cases with source confirmation | ")
                .append(writeCases).append(" / ").append(writeCases).append(" |\n")
                .append("| PARTIAL mapping cases | ").append(partial).append(" |\n")
                .append("| Dataset SHA-256 | `").append(dataset.sha256()).append("` |\n\n")
                .append("**Structural feasibility: PASS.** The next gate is executable ")
                .append("feasibility after mapping ABCD account/order slots into the ")
                .append("sandbox.\n\n")
                .append("## Distribution\n\n")
                .append("### Flow\n\n")
                .append("| Flow | Cases |\n")
                .append("|---|---:|\n");
        count(cases, item -> item.source().flow()).forEach((key, value) ->
                markdown.append("| `").append(key).append("` | ")
                        .append(value).append(" |\n"));
        markdown.append("\n### Intent\n\n")
                .append("| Intent | Cases |\n")
                .append("|---|---:|\n");
        count(cases, item -> item.mapping().requestedIntent()).forEach((key, value) ->
                markdown.append("| `").append(key).append("` | ")
                        .append(value).append(" |\n"));
        markdown.append("\n### Mapping Status\n\n")
                .append("| Status | Cases |\n")
                .append("|---|---:|\n");
        count(cases, item -> item.mapping().status()).forEach((key, value) ->
                markdown.append("| `").append(key).append("` | ")
                        .append(value).append(" |\n"));
        markdown.append("\n## Action Coverage\n\n")
                .append("| ABCD action | Cases |\n")
                .append("|---|---:|\n");
        actionCounts(cases).forEach((key, value) ->
                markdown.append("| `").append(key).append("` | ")
                        .append(value).append(" |\n"));
        markdown.append("\n## Unmapped Actions\n\n")
                .append("| ABCD action | Cases |\n")
                .append("|---|---:|\n");
        unmappedActionCounts(cases).forEach((key, value) ->
                markdown.append("| `").append(key).append("` | ")
                        .append(value).append(" |\n"));
        markdown.append("\n## Unmapped Intent\n\n")
                .append("| Intent concern | Cases |\n")
                .append("|---|---:|\n");
        unmappedIntentCounts(cases).forEach((key, value) ->
                markdown.append("| `").append(key).append("` | ")
                        .append(value).append(" |\n"));
        markdown.append("\n## Case Index\n\n")
                .append("| Case | Dialogue | Flow / Subflow | Intent | Status | Write | Required tools |\n")
                .append("|---|---:|---|---|---|---|---|\n");
        for (AbcdDerivedCase item : cases) {
            markdown.append("| `").append(item.caseId()).append("` | ")
                    .append(item.source().dialogueId()).append(" | ")
                    .append(item.source().flow()).append(" / ")
                    .append(item.source().subflow()).append(" | ")
                    .append(item.mapping().requestedIntent()).append(" | ")
                    .append(item.mapping().status()).append(" | ")
                    .append(item.mapping().writeCase() ? "yes" : "no").append(" | ")
                    .append(String.join(", ", item.mapping().requiredTools()))
                    .append(" |\n");
        }
        markdown.append("\n## Interpretation\n\n")
                .append("- `FULL` means every ABCD action is either mapped to one of ")
                .append("the eight tools or handled by Runtime workflow logic.\n")
                .append("- `PARTIAL` means at least one source action is intentionally ")
                .append("left unsupported, or the user asks for a mutation that the ")
                .append("dialogue did not execute. The expected decision is refusal ")
                .append("rather than pretending a read tool changed the order.\n")
                .append("- A write case is included only when an original customer turn ")
                .append("explicitly requests a refund or return. No confirmation text is ")
                .append("fabricated.\n")
                .append("- ABCD account/order identifiers still need an adapter before ")
                .append("these cases can run against the current `account-a/order-a` ")
                .append("sandbox. This is the next feasibility gate.\n");
        return markdown.toString();
    }

    private static Map<String, Integer> count(
            List<AbcdDerivedCase> cases,
            java.util.function.Function<AbcdDerivedCase, String> classifier) {
        return cases.stream().collect(Collectors.groupingBy(
                classifier,
                LinkedHashMap::new,
                Collectors.summingInt(ignored -> 1)));
    }

    private static Map<String, Integer> actionCounts(List<AbcdDerivedCase> cases) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        cases.stream()
                .flatMap(item -> item.source().actions().stream())
                .forEach(action -> counts.merge(action.action(), 1, Integer::sum));
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (left, right) -> left,
                        LinkedHashMap::new));
    }

    private static Map<String, Integer> unmappedActionCounts(
            List<AbcdDerivedCase> cases) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        cases.forEach(item -> item.mapping().unmappedActions()
                .forEach(action -> counts.merge(action, 1, Integer::sum)));
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        Map.Entry::getValue,
                        (left, right) -> left,
                        LinkedHashMap::new));
    }

    private static Map<String, Integer> unmappedIntentCounts(
            List<AbcdDerivedCase> cases) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        cases.stream()
                .map(item -> item.mapping().unmappedIntent())
                .filter(value -> value != null && !value.isBlank())
                .forEach(action -> counts.merge(action, 1, Integer::sum));
        return counts;
    }

    private static boolean positiveAmount(Object value) {
        if (value == null) {
            return false;
        }
        try {
            return new BigDecimal(value.toString()).signum() > 0;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String deterministicHash(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record Candidate(
            Dialogue dialogue,
            AbcdDerivedCase.Source source,
            AbcdDerivedCase.Request request,
            AbcdDerivedCase.Mapping mapping,
            AbcdDerivedCase.Risk risk) {
    }

    public record Result(
            AbcdDatasetReader.Dataset dataset,
            List<AbcdDerivedCase> cases,
            Path casesPath,
            Path summaryPath,
            Path reportPath,
            AbcdCaseValidator.ValidationResult validation) {
    }
}
