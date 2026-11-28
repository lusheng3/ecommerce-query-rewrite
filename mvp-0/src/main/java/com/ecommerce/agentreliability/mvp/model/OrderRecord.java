package com.ecommerce.agentreliability.mvp.model;

import java.math.BigDecimal;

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
