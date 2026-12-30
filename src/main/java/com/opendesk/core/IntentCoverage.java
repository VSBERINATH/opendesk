package com.opendesk.core;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Self-check after the AI replies: was every problem the customer raised actually handled?
 *
 * Small models often answer the first problem and forget the rest. We know the problems
 * (intents) before the AI speaks, and we know which tools it called, so plain Java can
 * spot what was missed and ask the AI to finish the job.
 */
public class IntentCoverage {

    /** Which tool calls count as "handled" for each intent. */
    private static final Map<IntentType, Set<String>> HANDLED_BY = new EnumMap<>(IntentType.class);

    /** Intents that need the customer's account, so they wait until the customer is verified. */
    private static final Set<IntentType> NEEDS_ACCOUNT = EnumSet.of(
        IntentType.CHECK_BALANCE, IntentType.PAY_BILL, IntentType.PAYMENT_STATUS,
        IntentType.BILLING_DISPUTE, IntentType.REFUND, IntentType.PAYMENT_PLAN);

    static {
        HANDLED_BY.put(IntentType.CHECK_BALANCE, Set.of("getAccountSummary"));
        HANDLED_BY.put(IntentType.PAY_BILL, Set.of("startSecurePayment")); // a plan is not a payment
        HANDLED_BY.put(IntentType.PAYMENT_STATUS, Set.of("checkPaymentStatus"));
        // looking at charges is not enough: the dispute must actually be opened
        HANDLED_BY.put(IntentType.BILLING_DISPUTE, Set.of("openBillingDispute"));
        HANDLED_BY.put(IntentType.REFUND, Set.of("openBillingDispute"));
        HANDLED_BY.put(IntentType.REPORT_LEAK, Set.of("reportLeak"));
        HANDLED_BY.put(IntentType.PAYMENT_PLAN, Set.of("setUpPaymentPlan"));
        HANDLED_BY.put(IntentType.COMPLAINT, Set.of("openComplaint"));
        HANDLED_BY.put(IntentType.SPEAK_TO_HUMAN, Set.of("requestHuman"));
        // FRAUD is handled in code (ticket + money block) and OTHER needs no tool
    }

    /**
     * @param intents       problems found in the message
     * @param toolsUsed     tools the AI called this turn
     * @param verified      whether the customer is verified now
     * @param handedToHuman whether a human handoff already exists
     * @param moneyBlocked  whether fraud blocked payments and refunds
     * @return the intents that still need handling (empty = all good)
     */
    public Set<IntentType> missing(Set<IntentType> intents, List<String> toolsUsed,
                                   boolean verified, boolean handedToHuman, boolean moneyBlocked) {
        Set<IntentType> missed = EnumSet.noneOf(IntentType.class);
        for (IntentType i : intents) {
            Set<String> tools = HANDLED_BY.get(i);
            if (tools == null) continue;                                   // FRAUD, OTHER
            if (NEEDS_ACCOUNT.contains(i) && !verified) continue;          // the AI should be asking to verify
            if (i == IntentType.SPEAK_TO_HUMAN && handedToHuman) continue; // code already handed over
            if (moneyBlocked && (i == IntentType.PAY_BILL || i == IntentType.REFUND)) continue;
            if (toolsUsed.stream().noneMatch(tools::contains)) missed.add(i);
        }
        return missed;
    }
}
