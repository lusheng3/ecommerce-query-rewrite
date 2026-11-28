package com.ecommerce.agentreliability.agent.model;

import java.math.BigDecimal;
import java.util.Map;

public final class DomainModels {
    private DomainModels() {
    }

    public record OrderRecord(
            String orderId,
            String customerId,
            String customerName,
            String status,
            String productSummary,
            BigDecimal paidAmount,
            BigDecimal refundedAmount,
            int itemCount,
            String deliveredAt) {

        public BigDecimal refundableAmount() {
            return paidAmount.subtract(refundedAmount).max(BigDecimal.ZERO);
        }
    }

    public record LogisticsRecord(
            String orderId,
            String carrier,
            String trackingNumber,
            String status,
            String lastEvent,
            String estimatedDelivery) {
    }

    public record PolicyRecord(String topic, String content, String source) {
    }

    public record ToolCall(String actionId, String tool, Map<String, Object> arguments) {
        public ToolCall {
            arguments = Map.copyOf(arguments);
        }
    }

    public record ToolResult(boolean success, String message, Map<String, Object> data) {
        public ToolResult {
            data = Map.copyOf(data);
        }

        public static ToolResult ok(String message, Map<String, Object> data) {
            return new ToolResult(true, message, data);
        }

        public static ToolResult error(String message) {
            return new ToolResult(false, message, Map.of());
        }
    }
}
