package com.opendesk.core;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starts a secure payment session. The AI never handles card numbers:
 * the customer types the card on their phone keypad (voice) or on the payment
 * provider's page (chat), and OpenDesk only receives "paid" or "failed".
 * In this demo the provider is simulated; nothing real is charged.
 */
public class PaymentService {

    public enum Status { WAITING_FOR_CUSTOMER, PAID, FAILED }

    public record PaymentSession(String id, String accountId, BigDecimal amount, Status status, Instant createdAt) {}

    private final Map<String, PaymentSession> sessions = new ConcurrentHashMap<>();
    private final AccountStore accounts;

    public PaymentService(AccountStore accounts) {
        this.accounts = accounts;
    }

    public PaymentSession start(String accountId, BigDecimal amount) {
        PaymentSession s = new PaymentSession("PAY-" + UUID.randomUUID().toString().substring(0, 8),
            accountId, amount, Status.WAITING_FOR_CUSTOMER, Instant.now());
        sessions.put(s.id(), s);
        return s;
    }

    /** Called by the payment provider (simulated here) when the customer has finished. */
    public Optional<PaymentSession> complete(String sessionId, boolean success) {
        PaymentSession s = sessions.get(sessionId);
        if (s == null || s.status() != Status.WAITING_FOR_CUSTOMER) return Optional.empty();
        PaymentSession done = new PaymentSession(s.id(), s.accountId(), s.amount(),
            success ? Status.PAID : Status.FAILED, s.createdAt());
        sessions.put(s.id(), done);
        if (success) accounts.markPaid(s.accountId(), s.amount());
        return Optional.of(done);
    }

    public Optional<PaymentSession> find(String id) {
        return Optional.ofNullable(sessions.get(id));
    }
}
