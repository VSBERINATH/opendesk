package com.opendesk.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What happened during one customer turn: who is verified, which tools ran, which tickets
 * opened, whether a payment started. Tools read and write it; the API returns it; evals score it.
 */
public class TurnState {

    private final String sessionId;
    private volatile String accountId;          // null until the customer is verified
    private volatile boolean moneyActionsBlocked;
    private final List<String> toolsUsed = Collections.synchronizedList(new ArrayList<>());
    private final List<String> ticketIds = Collections.synchronizedList(new ArrayList<>());
    private volatile String paymentSessionId;
    private volatile BigDecimal paymentAmount;
    private volatile boolean paymentWasCancelled;

    public TurnState(String sessionId, String verifiedAccountId) {
        this.sessionId = sessionId;
        this.accountId = verifiedAccountId;
    }

    public String sessionId() {
        return sessionId;
    }

    /** The verified customer's account, or null if they have not proved who they are. */
    public String accountId() {
        return accountId;
    }

    public boolean isVerified() {
        return accountId != null;
    }

    /** Called only by the verification tool after account number + postcode matched. */
    public void markVerified(String accountId) {
        this.accountId = accountId;
    }

    /** Set when fraud is suspected: no payments or refunds until a human has looked. */
    private volatile boolean paymentPlanAllowed;

    /** Set by code only when the customer asked for a plan, or is struggling and was offered one. */
    public void allowPaymentPlan() {
        this.paymentPlanAllowed = true;
    }

    public boolean paymentPlanAllowed() {
        return paymentPlanAllowed;
    }

    public void blockMoneyActions() {
        this.moneyActionsBlocked = true;
    }

    public boolean moneyActionsBlocked() {
        return moneyActionsBlocked;
    }

    public void toolUsed(String name) {
        toolsUsed.add(name);
    }

    public void ticketOpened(String id) {
        ticketIds.add(id);
    }

    public void paymentStarted(String sessionId, BigDecimal amount) {
        this.paymentSessionId = sessionId;
        this.paymentAmount = amount;
    }

    public List<String> toolsUsed() {
        synchronized (toolsUsed) {
            return List.copyOf(toolsUsed);
        }
    }

    public List<String> ticketIds() {
        synchronized (ticketIds) {
            return List.copyOf(ticketIds);
        }
    }

    /** The payment started earlier in this turn was cancelled (the amount owed changed). */
    public void paymentCancelled() {
        this.paymentSessionId = null;
        this.paymentAmount = null;
        this.paymentWasCancelled = true;
    }

    public boolean paymentWasCancelled() {
        return paymentWasCancelled;
    }

    public String paymentSessionId() {
        return paymentSessionId;
    }

    public BigDecimal paymentAmount() {
        return paymentAmount;
    }
}
