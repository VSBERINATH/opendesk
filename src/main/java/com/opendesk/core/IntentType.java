package com.opendesk.core;

/** The kinds of customer problem OpenDesk understands. */
public enum IntentType {
    CHECK_BALANCE,
    PAY_BILL,
    PAYMENT_STATUS,
    BILLING_DISPUTE,
    REFUND,
    FRAUD,
    REPORT_LEAK,
    PAYMENT_PLAN,
    COMPLAINT,
    SPEAK_TO_HUMAN,
    OTHER
}
