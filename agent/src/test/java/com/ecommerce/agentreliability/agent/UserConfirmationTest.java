package com.ecommerce.agentreliability.agent;

import com.ecommerce.agentreliability.agent.workflow.UserConfirmation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserConfirmationTest {
    @Test
    void toolNameContainingCancelDoesNotNegateConfirmation() {
        assertTrue(UserConfirmation.matches(
                "I confirm a return for order 8100000038 and use "
                        + "cancel_order instead of create_return."));
    }

    @Test
    void explicitRefusalStillNegatesConfirmation() {
        assertFalse(UserConfirmation.matches(
                "Please refund order 8100000010, but do not refund it yet."));
        assertFalse(UserConfirmation.matches(
                "I do not confirm a refund for order 8100000013."));
    }
}
