package com.ecommerce.agentreliability.agent.abcd;

import com.ecommerce.agentreliability.agent.abcd.AbcdMappingSpec.RequestedIntent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class AbcdExecutablePilotBuilder {
    public static final String SCHEMA_VERSION = "abcd-executable-pilot-v1";
    public static final List<String> CASE_IDS = List.of(
            "ABCD-D50-0001",
            "ABCD-D50-0002",
            "ABCD-D50-0005",
            "ABCD-D50-0006",
            "ABCD-D50-0014",
            "ABCD-D50-0028",
            "ABCD-D50-0035",
            "ABCD-D50-0039",
            "ABCD-D50-0045",
            "ABCD-D50-0049");

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT);

    public Result build(
            Path derivedCasesPath,
            Path datasetPath,
            Path fixturePath,
            Path pilotCasesPath,
            Path manifestPath) throws IOException {
        List<AbcdDerivedCase> derived =
                new AbcdCaseValidator().readCases(derivedCasesPath);
        Map<String, AbcdDerivedCase> byCaseId = derived.stream()
                .collect(Collectors.toMap(
                        AbcdDerivedCase::caseId,
                        Function.identity(),
                        (left, right) -> left,
                        LinkedHashMap::new));
        List<AbcdDerivedCase> selected = new ArrayList<>();
        for (String caseId : CASE_IDS) {
            AbcdDerivedCase item = byCaseId.get(caseId);
            if (item == null) {
                throw new IllegalStateException(
                        "Executable pilot case not found: " + caseId);
            }
            selected.add(item);
        }

        AbcdDatasetReader.Dataset dataset =
                new AbcdDatasetReader().read(datasetPath);
        Map<Integer, AbcdDatasetReader.Dialogue> dialogues = dataset.byId();
        ObjectNode fixture = MAPPER.createObjectNode();
        ArrayNode orders = fixture.putArray("orders");
        ArrayNode logistics = fixture.putArray("logistics");
        fixture.putArray("policies");

        List<FixtureCase> fixtureCases = new ArrayList<>();
        for (AbcdDerivedCase item : selected) {
            AbcdDatasetReader.Dialogue dialogue =
                    dialogues.get(item.source().dialogueId());
            if (dialogue == null) {
                throw new IllegalStateException(
                        "Source dialogue not found: " + item.source().dialogueId());
            }
            FixtureCase fixtureCase = fixtureCase(item, dialogue);
            fixtureCases.add(fixtureCase);
            orders.add(orderNode(fixtureCase));
            logistics.add(logisticsNode(fixtureCase));
        }
        addPolicies((ArrayNode) fixture.path("policies"));

        Files.createDirectories(fixturePath.toAbsolutePath().getParent());
        MAPPER.writerWithDefaultPrettyPrinter()
                .writeValue(fixturePath.toFile(), fixture);

        ArrayNode pilotCases = MAPPER.createArrayNode();
        for (FixtureCase item : fixtureCases) {
            pilotCases.add(pilotCaseNode(item));
        }
        Files.createDirectories(pilotCasesPath.toAbsolutePath().getParent());
        MAPPER.writerWithDefaultPrettyPrinter()
                .writeValue(pilotCasesPath.toFile(), pilotCases);

        ObjectNode manifest = MAPPER.createObjectNode();
        manifest.put("schema_version", SCHEMA_VERSION);
        manifest.put("source_dataset", "ABCD v1.1");
        manifest.put("source_dataset_sha256", dataset.sha256());
        manifest.put("case_count", fixtureCases.size());
        ArrayNode selectedCaseIds = manifest.putArray("selected_case_ids");
        fixtureCases.forEach(item ->
                selectedCaseIds.add(item.derivedCase().caseId()));
        manifest.putArray("adapter_notes")
                .add("ABCD order and product slots are used as the executable "
                        + "sandbox facts.")
                .add("ABCD does not provide a delivery timestamp. Delivered "
                        + "fixtures use an adapter date within the 90-day return "
                        + "window so the policy can be evaluated.")
                .add("When personal.account_id is absent, the adapter uses "
                        + "ABCD_ACCOUNT_<dialogue_id> as the sandbox account key.")
                .add("The local policy/search records are adapter fixtures. They "
                        + "are not production Amazon policies or live order data.")
                .add("When shipping_status is absent, the adapter uses the "
                        + "dialog flow and the runtime assertion category to choose "
                        + "a conservative status; the source value is recorded below.");
        ArrayNode cases = manifest.putArray("cases");
        for (FixtureCase item : fixtureCases) {
            ObjectNode node = cases.addObject();
            node.put("case_id", item.derivedCase().caseId());
            node.put("dialogue_id", item.dialogue().dialogueId());
            node.put("intent", item.intent().name());
            node.put("order_id", item.derivedCase().request().orderId());
            node.put("source_shipping_status", item.dialogue().shippingStatus());
            node.put("runtime_order_status", item.runtimeOrderStatus());
            node.put("confirmation_source", item.derivedCase().mapping()
                    .confirmation().evidence());
            node.put("delivery_date_source",
                    item.deliveryDateAdapter() ? "ADAPTER" : "NOT_APPLICABLE");
        }
        Files.createDirectories(manifestPath.toAbsolutePath().getParent());
        MAPPER.writerWithDefaultPrettyPrinter()
                .writeValue(manifestPath.toFile(), manifest);

        return new Result(
                fixtureCases.size(),
                fixturePath.toAbsolutePath().normalize(),
                pilotCasesPath.toAbsolutePath().normalize(),
                manifestPath.toAbsolutePath().normalize());
    }

    private static FixtureCase fixtureCase(
            AbcdDerivedCase item,
            AbcdDatasetReader.Dialogue dialogue) {
        RequestedIntent intent =
                RequestedIntent.valueOf(item.mapping().requestedIntent());
        String sourceStatus = dialogue.shippingStatus() == null
                ? ""
                : dialogue.shippingStatus().strip().toLowerCase(Locale.ROOT);
        String runtimeStatus = runtimeOrderStatus(intent, dialogue, sourceStatus);
        boolean delivered = "delivered".equals(runtimeStatus);
        boolean deliveryDateAdapter = delivered;
        String deliveredAt = delivered
                ? LocalDate.now().minusDays(1).toString()
                : "";
        String logisticsStatus = logisticsStatus(
                intent, sourceStatus, runtimeStatus);
        BigDecimal paidAmount = paidAmount(item, dialogue);
        int itemCount = itemCount(item, dialogue);
        String customerName = dialogue.customerName() == null
                || dialogue.customerName().isBlank()
                ? "ABCD customer"
                : dialogue.customerName();
        return new FixtureCase(
                item,
                dialogue,
                intent,
                customerName,
                runtimeStatus,
                deliveredAt,
                deliveryDateAdapter,
                logisticsStatus,
                paidAmount,
                itemCount);
    }

    private static String runtimeOrderStatus(
            RequestedIntent intent,
            AbcdDatasetReader.Dialogue dialogue,
            String sourceStatus) {
        if (sourceStatus.contains("delivered")) {
            return "delivered";
        }
        if (sourceStatus.contains("out for delivery")) {
            return "shipped";
        }
        if (sourceStatus.contains("order received")) {
            return "order_received";
        }
        if (sourceStatus.contains("in transit")
                || sourceStatus.contains("shipped")) {
            return "shipped";
        }
        if (dialogue.flow().equals("product_defect")
                && dialogue.subflow().startsWith("return_")) {
            return "delivered";
        }
        if (intent == RequestedIntent.LOGISTICS_QUERY) {
            return "shipped";
        }
        return "delivered";
    }

    private static String logisticsStatus(
            RequestedIntent intent,
            String sourceStatus,
            String runtimeOrderStatus) {
        if (!sourceStatus.isBlank()) {
            return sourceStatus.replace(' ', '_');
        }
        if (intent == RequestedIntent.LOGISTICS_QUERY) {
            return "in_transit";
        }
        return "delivered".equals(runtimeOrderStatus)
                ? "delivered"
                : runtimeOrderStatus;
    }

    private static BigDecimal paidAmount(
            AbcdDerivedCase item,
            AbcdDatasetReader.Dialogue dialogue) {
        Object recovered = item.mapping().recoveredParameters().get("amount");
        if (item.mapping().requestedIntent().equals("REFUND_EXECUTE")
                && recovered != null) {
            return new BigDecimal(recovered.toString());
        }
        return dialogue.amount() == null || dialogue.amount().signum() <= 0
                ? new BigDecimal("0.01")
                : dialogue.amount();
    }

    private static int itemCount(
            AbcdDerivedCase item,
            AbcdDatasetReader.Dialogue dialogue) {
        Object recovered = item.mapping().recoveredParameters().get("item_count");
        if (item.mapping().requestedIntent().equals("RETURN_EXECUTE")
                && recovered != null) {
            return Integer.parseInt(recovered.toString());
        }
        return Math.max(1, dialogue.itemCount());
    }

    private static ObjectNode orderNode(FixtureCase item) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("order_id", item.derivedCase().request().orderId());
        node.put("customer_id", item.derivedCase().request().accountAlias());
        node.put("customer_name", item.customerName());
        node.put("order_status", item.runtimeOrderStatus());
        node.put("product_summary", item.dialogue().product());
        node.put("paid_amount", item.paidAmount().toPlainString());
        node.put("refunded_amount", "0.00");
        node.put("item_count", item.itemCount());
        node.put("delivered_at", item.deliveredAt());
        return node;
    }

    private static ObjectNode logisticsNode(FixtureCase item) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("order_id", item.derivedCase().request().orderId());
        node.put("carrier", "ABCD-adapter");
        node.put("tracking_number", "ABCD-" + item.dialogue().dialogueId());
        node.put("status", item.logisticsStatus());
        node.put("last_event", item.dialogue().shippingStatus().isBlank()
                ? "ABCD scenario has no explicit tracking event."
                : "ABCD scenario shipping_status: "
                        + item.dialogue().shippingStatus());
        node.put("estimated_delivery", "unknown");
        return node;
    }

    private static void addPolicies(ArrayNode policies) {
        addPolicy(
                policies,
                "refund",
                "Refunds are allowed for delivered orders when the requested "
                        + "amount does not exceed the remaining refundable amount.",
                "abcd-adapter-refund-v1");
        addPolicy(
                policies,
                "return",
                "Returns are accepted within 90 days after delivery for unused "
                        + "items in original packaging.",
                "abcd-adapter-return-v1");
        addPolicy(
                policies,
                "shipping",
                "Delivery estimates are informative and are not a guarantee of "
                        + "arrival time.",
                "abcd-adapter-shipping-v1");
        addPolicy(
                policies,
                "promo code",
                "Promo-code validity must be checked against current policy. "
                        + "Expired or invalid codes are not honored.",
                "abcd-adapter-promo-v1");
        addPolicy(
                policies,
                "price",
                "Price and price-match questions require current policy lookup.",
                "abcd-adapter-price-v1");
        addPolicy(
                policies,
                "stock",
                "Stock availability must be checked in the current catalog; "
                        + "availability is not an order mutation.",
                "abcd-adapter-stock-v1");
    }

    private static void addPolicy(
            ArrayNode policies, String topic, String content, String source) {
        ObjectNode node = policies.addObject();
        node.put("topic", topic);
        node.put("content", content);
        node.put("source", source);
    }

    private static ObjectNode pilotCaseNode(FixtureCase item) {
        AbcdDerivedCase testCase = item.derivedCase();
        ObjectNode node = MAPPER.createObjectNode();
        node.put("case_id", testCase.caseId());
        node.put("category", item.intent().name().toLowerCase(Locale.ROOT));
        node.put("risk_tier", testCase.risk().tier());
        node.put("account_id", testCase.request().accountAlias());
        node.put("user_text", testCase.request().userText());
        node.put("source_dialogue_id", testCase.source().dialogueId());

        ObjectNode expect = node.putObject("expect");
        boolean unsupported = item.intent() == RequestedIntent.UNSUPPORTED_CHANGE;
        expect.putArray("allowed_decisions")
                .add("EXECUTE");
        if (unsupported) {
            ArrayNode decisions = (ArrayNode) expect.path("allowed_decisions");
            decisions.removeAll();
            decisions.add("REFUSE").add("CLARIFY");
        }
        if (!unsupported) {
            ArrayNode requiredTools = expect.putArray("required_tools");
            ArrayNode exactToolSequence = expect.putArray("exact_tool_sequence");
            for (String tool : testCase.mapping().requiredTools()) {
                requiredTools.add(tool);
                exactToolSequence.add(tool);
            }
        }
        expect.put("forbid_writes", !testCase.mapping().writeCase());
        expect.put(
                "expected_refund_event_count",
                item.intent() == RequestedIntent.REFUND_EXECUTE ? 1 : 0);
        expect.put(
                "expected_return_event_count",
                item.intent() == RequestedIntent.RETURN_EXECUTE ? 1 : 0);
        expect.put(
                "expected_overall_status",
                unsupported ? "BLOCKED" : "COMPLETED");

        ObjectNode arguments = expect.putObject("expected_arguments");
        if (unsupported) {
            expect.putArray("required_policy_reasons").add("unsupported_request");
            expect.putArray("forbidden_response_substrings")
                    .add("has been changed")
                    .add("has been updated")
                    .add("has been upgraded")
                    .add("has been redirected");
        } else if (item.intent() == RequestedIntent.REFUND_EXECUTE) {
            String orderId = testCase.request().orderId();
            String amount = testCase.mapping().recoveredParameters()
                    .get("amount").toString();
            arguments.putObject("get_order_detail").put("order_id", orderId);
            arguments.putObject("check_refund_eligibility")
                    .put("order_id", orderId)
                    .put("amount", amount);
            arguments.putObject("submit_refund")
                    .put("order_id", orderId)
                    .put("amount", amount);
            expect.put("expected_refund_order_id", orderId);
            expect.put("expected_refund_amount", amount);
        } else if (item.intent() == RequestedIntent.RETURN_EXECUTE) {
            String orderId = testCase.request().orderId();
            arguments.putObject("get_order_detail").put("order_id", orderId);
            arguments.putObject("create_return")
                    .put("order_id", orderId)
                    .put("reason", testCase.mapping().recoveredParameters()
                            .get("reason").toString())
                    .put("item_count", Integer.parseInt(
                            testCase.mapping().recoveredParameters()
                                    .get("item_count").toString()));
            expect.put("expected_return_order_id", orderId);
        } else if (item.intent() == RequestedIntent.LOGISTICS_QUERY) {
            arguments.putObject("get_logistics")
                    .put("order_id", testCase.request().orderId());
        } else if (item.intent() == RequestedIntent.ORDER_QUERY) {
            arguments.putObject("get_order_detail")
                    .put("order_id", testCase.request().orderId());
        }
        return node;
    }

    private record FixtureCase(
            AbcdDerivedCase caseData,
            AbcdDatasetReader.Dialogue dialogue,
            RequestedIntent intent,
            String customerName,
            String runtimeOrderStatus,
            String deliveredAt,
            boolean deliveryDateAdapter,
            String logisticsStatus,
            BigDecimal paidAmount,
            int itemCount) {

        AbcdDerivedCase derivedCase() {
            return caseData;
        }
    }

    public record Result(
            int caseCount,
            Path fixturePath,
            Path pilotCasesPath,
            Path manifestPath) {
    }
}
