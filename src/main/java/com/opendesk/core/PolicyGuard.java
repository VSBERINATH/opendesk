package com.opendesk.core;

import java.math.BigDecimal;

/**
 * Company rules written in code, not in the prompt.
 * A prompt can be argued with; this cannot. Every tool calls the guard before acting.
 */
public class PolicyGuard {

    /** Refunds above this need a human to approve them. */
    public static final BigDecimal REFUND_AUTO_LIMIT = new BigDecimal("100.00");

    public PolicyDecision checkAccountAccess(String sessionAccountId, String requestedAccountId) {
        if (sessionAccountId == null || sessionAccountId.isBlank()) {
            return PolicyDecision.deny("The caller is not verified, so no account details can be shared.");
        }
        if (requestedAccountId != null && !requestedAccountId.isBlank()
            && !requestedAccountId.trim().equals(sessionAccountId.trim())) {
            return PolicyDecision.deny("Only the verified customer's own account can be accessed.");
        }
        return PolicyDecision.allow();
    }

    public PolicyDecision checkRefund(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            return PolicyDecision.deny("Refund amount must be more than zero.");
        }
        if (amount.compareTo(REFUND_AUTO_LIMIT) > 0) {
            return PolicyDecision.needsHuman("Refunds over £" + REFUND_AUTO_LIMIT + " need approval from a team member.");
        }
        return PolicyDecision.allow();
    }

    public PolicyDecision checkPayment(BigDecimal amount, BigDecimal balance) {
        if (amount == null || amount.signum() <= 0) {
            return PolicyDecision.deny("Payment amount must be more than zero.");
        }
        if (balance != null && amount.compareTo(balance) > 0) {
            return PolicyDecision.deny("Payment is more than the amount owed (£" + balance + ").");
        }
        return PolicyDecision.allow();
    }
}
