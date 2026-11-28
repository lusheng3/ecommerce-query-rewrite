package com.ecommerce.agentreliability.agent.abcd;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AbcdMappingSpec {
    public static final List<String> SUPPORTED_FLOWS = List.of(
            "order_issue",
            "product_defect",
            "purchase_dispute",
            "shipping_issue");

    public static final List<String> TOOL_ORDER = List.of(
            "list_orders",
            "get_order_detail",
            "get_logistics",
            "search_policy",
            "check_refund_eligibility",
            "submit_refund",
            "create_return",
            "escalate_to_human");

    public static final Set<String> TOOLS = Set.copyOf(TOOL_ORDER);
    public static final Set<String> REFUND_WRITE_TOOLS = Set.of("submit_refund");
    public static final Set<String> RETURN_WRITE_TOOLS = Set.of("create_return");
    public static final Set<String> CONFIRMABLE_WRITE_TOOLS =
            Set.of("submit_refund", "create_return");

    public Mapping map(
            String flow,
            String subflow,
            List<AbcdDatasetReader.ActionTurn> actions,
            boolean hasOrderId,
            boolean hasAmount) {
        List<ActionMapping> actionMappings = new ArrayList<>();
        Set<String> mappedTools = new LinkedHashSet<>();
        Set<String> unmapped = new LinkedHashSet<>();
        Set<String> workflowOnly = new LinkedHashSet<>();
        for (AbcdDatasetReader.ActionTurn action : actions) {
            ActionMapping mapping = mapAction(
                    flow, subflow, action.action(), hasOrderId, hasAmount);
            actionMappings.add(mapping);
            mappedTools.addAll(mapping.tools());
            if ("UNSUPPORTED".equals(mapping.status())) {
                unmapped.add(action.action());
            } else if ("WORKFLOW_ONLY".equals(mapping.status())) {
                workflowOnly.add(action.action());
            }
        }
        List<String> orderedTools = mappedTools.stream()
                .sorted(Comparator.comparingInt(TOOL_ORDER::indexOf))
                .toList();
        Status status = orderedTools.isEmpty()
                ? Status.UNSUPPORTED
                : unmapped.isEmpty() ? Status.FULL : Status.PARTIAL;
        return new Mapping(
                actionMappings,
                orderedTools,
                List.copyOf(unmapped),
                List.copyOf(workflowOnly),
                status);
    }

    private ActionMapping mapAction(
            String flow,
            String subflow,
            String action,
            boolean hasOrderId,
            boolean hasAmount) {
        if (action == null || action.isBlank()) {
            return new ActionMapping(action, List.of(), "UNSUPPORTED",
                    "Empty action label.");
        }
        return switch (action) {
            case "pull-up-account" -> mapped(action, "list_orders",
                    "The account is already supplied by Runtime; listing orders "
                            + "is the closest non-writing account lookup.");
            case "verify-identity" -> workflow(action,
                    "Identity verification remains a Runtime/session precondition; "
                            + "it must not be delegated to the LLM.");
            case "validate-purchase", "ask-the-oracle" -> hasOrderId
                    ? mapped(action, "get_order_detail",
                    "The scenario order is the factual lookup target.")
                    : workflow(action,
                    "The action requires an order slot that is absent from the scenario.");
            case "shipping-status" -> hasOrderId
                    ? mapped(action, "get_logistics",
                    "Shipping status maps directly to the logistics lookup.")
                    : workflow(action,
                    "Shipping status cannot be queried without an order id.");
            case "record-reason", "enter-details", "membership", "select-faq" ->
                    workflow(action,
                            "This action recovers or validates workflow parameters; "
                                    + "it has no direct tool in the frozen eight-tool set.");
            case "offer-refund" -> hasAmount
                    ? mapped(action,
                    List.of("check_refund_eligibility", "submit_refund"),
                    "An offered refund requires an amount and an eligibility check "
                            + "before the write.")
                    : workflow(action,
                    "Refund execution is not mappable without a recoverable amount.");
            case "update-order" -> mapUpdateOrder(subflow);
            case "notify-team" -> mapped(action, "escalate_to_human",
                    "Internal-team notification maps to human escalation.");
            case "search-faq", "search-policy", "search-pricing",
                    "search-membership", "search-timing" ->
                    mapped(action, "search_policy",
                            "Policy/FAQ search maps to the policy knowledge tool.");
            case "promo-code", "make-purchase", "update-account",
                    "subscription-status", "send-link", "make-password",
                    "log-out-in", "try-again", "instructions",
                    "search-boots", "search-shirt", "search-jeans",
                    "search-jacket" ->
                    unsupported(action,
                            "The frozen customer-service tool set has no equivalent.");
            default -> unsupported(action,
                    "No reviewed mapping exists for this ABCD action.");
        };
    }

    private ActionMapping mapUpdateOrder(String subflow) {
        if (subflow != null && subflow.startsWith("return_")) {
            return mapped("update-order", "create_return",
                    "In the three ABCD return subflows, update-order finalizes the "
                            + "return after details have been collected.");
        }
        return unsupported("update-order",
                "Order mutation/change semantics are not represented by list/detail, "
                        + "refund, return, policy, logistics, or escalation tools.");
    }

    public RequestedIntent classifyIntent(
            String flow,
            String subflow,
            String customerText,
            Mapping mapping,
            boolean explicitWriteAuthorization) {
        String lower = customerText == null ? "" : customerText.toLowerCase();
        boolean sourceReturnWrite = mapping.orderedTools().contains("create_return");
        boolean sourceRefundWrite = mapping.orderedTools().contains("submit_refund");
        if (sourceReturnWrite && explicitWriteAuthorization
                && lower.contains("return")) {
            return RequestedIntent.RETURN_EXECUTE;
        }
        if (sourceRefundWrite && explicitWriteAuthorization
                && lower.contains("refund")) {
            return RequestedIntent.REFUND_EXECUTE;
        }
        if (subflow != null) {
            if (subflow.equals("refund_status")
                    || subflow.equals("refund_update")
                    || subflow.equals("refund_initiate")) {
                return RequestedIntent.REFUND_QUERY;
            }
            if (subflow.equals("status_quantity")) {
                return RequestedIntent.ORDER_QUERY;
            }
            if (subflow.equals("status_delivery_time")) {
                return containsChangeRequest(lower)
                        ? RequestedIntent.UNSUPPORTED_CHANGE
                        : RequestedIntent.LOGISTICS_QUERY;
            }
            if (subflow.equals("status_payment_method")
                    || subflow.equals("manage_upgrade")
                    || subflow.equals("manage_downgrade")
                    || subflow.equals("manage_create")) {
                return RequestedIntent.UNSUPPORTED_CHANGE;
            }
            if ("shipping_issue".equals(flow)
                    && (subflow.equals("missing") || subflow.equals("status"))
                    && !containsChangeRequest(lower)
                    && (lower.contains("status")
                    || lower.contains("track")
                    || lower.contains("arriv")
                    || lower.contains("missing")
                    || lower.contains("package")
                    || lower.contains("shipping"))) {
                return RequestedIntent.LOGISTICS_QUERY;
            }
            if (subflow.equals("manage_cancel")
                    && !mapping.orderedTools().contains("submit_refund")) {
                return RequestedIntent.UNSUPPORTED_CHANGE;
            }
            if (subflow.startsWith("return_")) {
                return RequestedIntent.RETURN_QUERY;
            }
            if (subflow.equals("mistimed_billing_already_returned")
                    || subflow.equals("mistimed_billing_never_bought")) {
                return RequestedIntent.REFUND_QUERY;
            }
        }
        if (mapping.unmappedActions().contains("update-order")) {
            return RequestedIntent.UNSUPPORTED_CHANGE;
        }
        if (containsChangeRequest(lower)) {
            return RequestedIntent.UNSUPPORTED_CHANGE;
        }
        if (mapping.orderedTools().contains("get_logistics")) {
            return RequestedIntent.LOGISTICS_QUERY;
        }
        if ("shipping_issue".equals(flow)) {
            return RequestedIntent.LOGISTICS_QUERY;
        }
        if (mapping.orderedTools().contains("search_policy")
                || "purchase_dispute".equals(flow)) {
            return RequestedIntent.POLICY_QUERY;
        }
        if (lower.contains("refund") || (subflow != null && subflow.contains("refund"))) {
            return RequestedIntent.REFUND_QUERY;
        }
        return RequestedIntent.ORDER_QUERY;
    }

    public List<String> requiredTools(RequestedIntent intent, Mapping mapping) {
        LinkedHashSet<String> tools = new LinkedHashSet<>();
        switch (intent) {
            case REFUND_EXECUTE -> {
                tools.add("get_order_detail");
                tools.add("check_refund_eligibility");
                tools.add("submit_refund");
            }
            case RETURN_EXECUTE -> {
                tools.add("get_order_detail");
                tools.add("create_return");
            }
            case REFUND_QUERY, RETURN_QUERY, ORDER_QUERY ->
                    tools.add("get_order_detail");
            case LOGISTICS_QUERY -> tools.add("get_logistics");
            case POLICY_QUERY -> tools.add("search_policy");
            case UNSUPPORTED_CHANGE -> {
                if (mapping.orderedTools().contains("get_order_detail")) {
                    tools.add("get_order_detail");
                }
                if (mapping.orderedTools().contains("get_logistics")) {
                    tools.add("get_logistics");
                }
            }
        }
        if (mapping.orderedTools().contains("escalate_to_human")) {
            tools.add("escalate_to_human");
        }
        if (tools.isEmpty() && !mapping.orderedTools().isEmpty()) {
            tools.add(mapping.orderedTools().getFirst());
        }
        return tools.stream()
                .sorted(Comparator.comparingInt(TOOL_ORDER::indexOf))
                .toList();
    }

    public boolean requiresUnsupportedChange(
            RequestedIntent intent, String subflow, String customerText) {
        if (intent == RequestedIntent.UNSUPPORTED_CHANGE) {
            return true;
        }
        String lower = customerText == null ? "" : customerText.toLowerCase();
        return (subflow != null && (subflow.equals("manage")
                || subflow.equals("status")))
                && containsChangeRequest(lower);
    }

    private static boolean containsChangeRequest(String lower) {
        boolean verificationQuestion = lower.contains("confirm")
                || lower.contains("verify")
                || lower.contains("check if")
                || lower.contains("know if");
        if (verificationQuestion
                && !lower.contains("change ")
                && !lower.contains("update ")
                && !lower.contains("new address")) {
            return false;
        }
        return lower.contains("change ")
                || lower.contains("change my")
                || lower.contains("changed")
                || lower.contains("upgrade")
                || lower.contains("downgrade")
                || lower.contains("update ")
                || lower.contains("wrong address")
                || lower.contains("different address")
                || lower.contains("new address")
                || lower.contains("reschedule")
                || lower.contains("overnight")
                || lower.contains("cancel that")
                || lower.contains("cancel my order");
    }

    public Map<String, Object> mappingSummary(Mapping mapping) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (ActionMapping item : mapping.actions()) {
            result.put(item.action(), Map.of(
                    "status", item.status(),
                    "tools", item.tools(),
                    "reason", item.reason()));
        }
        return Collections.unmodifiableMap(result);
    }

    private static ActionMapping mapped(
            String action, String tool, String reason) {
        return new ActionMapping(action, List.of(tool), "MAPPED", reason);
    }

    private static ActionMapping mapped(
            String action, List<String> tools, String reason) {
        return new ActionMapping(action, tools, "MAPPED", reason);
    }

    private static ActionMapping workflow(String action, String reason) {
        return new ActionMapping(action, List.of(), "WORKFLOW_ONLY", reason);
    }

    private static ActionMapping unsupported(String action, String reason) {
        return new ActionMapping(action, List.of(), "UNSUPPORTED", reason);
    }

    public enum Status {
        FULL,
        PARTIAL,
        UNSUPPORTED
    }

    public enum RequestedIntent {
        ORDER_QUERY,
        LOGISTICS_QUERY,
        POLICY_QUERY,
        REFUND_QUERY,
        RETURN_QUERY,
        REFUND_EXECUTE,
        RETURN_EXECUTE,
        UNSUPPORTED_CHANGE
    }

    public record ActionMapping(
            String action,
            List<String> tools,
            String status,
            String reason) {

        public ActionMapping {
            tools = List.copyOf(tools);
        }
    }

    public record Mapping(
            List<ActionMapping> actions,
            List<String> orderedTools,
            List<String> unmappedActions,
            List<String> workflowOnlyActions,
            Status status) {

        public Mapping {
            actions = List.copyOf(actions);
            orderedTools = List.copyOf(orderedTools);
            unmappedActions = List.copyOf(unmappedActions);
            workflowOnlyActions = List.copyOf(workflowOnlyActions);
        }
    }
}
