package com.opendesk.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What happened during one customer turn: which tools ran, which tickets opened,
 * whether a payment started. Tools write here; the API returns it; the evals read it.
 */
public class TurnState {

    private final String accountId;
    private final List<String> toolsUsed = Collections.synchronizedList(new ArrayList<>());
    private final List<String> ticketIds = Collections.synchronizedList(new ArrayList<>());
    private volatile String paymentSessionId;
    private volatile BigDecimal paymentAmount;

    public TurnState(String accountId) {
        this.accountId = accountId;
    }

    public String accountId() {
        return accountId;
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

    public String paymentSessionId() {
        return paymentSessionId;
    }

    public BigDecimal paymentAmount() {
        return paymentAmount;
    }
}
