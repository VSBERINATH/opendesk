package com.opendesk.core;

/** The kinds of customer problem OpenDesk understands. */
public enum IntentType {
    CHECK_BALANCE,
    PAY_BILL,
    BILLING_DISPUTE,
    REFUND,
    REPORT_LEAK,
    PAYMENT_PLAN,
    COMPLAINT,
    SPEAK_TO_HUMAN,
    OTHER
}
