package com.opendesk.core;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Secure payments, with protection against paying twice.
 *
 * The AI never handles card numbers: the customer types the card on their phone keypad
 * (voice) or the provider's page (chat), and OpenDesk only receives "paid" or "failed".
 *
 * Double-payment rules (in code, not in the prompt):
 *   1. If a payment is already waiting for this account, reuse it instead of starting another.
 *   2. If this account already paid in the last 24 hours, stop and ask the customer to confirm.
 *   3. Provider callbacks are idempotent: a repeated "paid" message never takes money twice.
 *
 * Every successful payment gets a transaction number (TXN-YYYYMMDD-000123) for receipts and disputes.
 * In this demo the provider is simulated; nothing real is charged.
 */
public class PaymentService {

    public enum Status { WAITING_FOR_CUSTOMER, PAID, FAILED, CANCELLED }

    public enum StartOutcome { STARTED, REUSED_PENDING, POSSIBLE_DUPLICATE }

    public record PaymentSession(String id, String accountId, BigDecimal amount, Status status,
                                 Instant createdAt, Instant completedAt, String transactionRef) {}

    public record StartResult(StartOutcome outcome, PaymentSession session) {}

    static final Duration PENDING_REUSE_WINDOW = Duration.ofMinutes(15);
    static final Duration DUPLICATE_WINDOW = Duration.ofHours(24);

    private final Map<String, PaymentSession> sessions = new ConcurrentHashMap<>();
    private final AccountStore accounts;
    private final Clock clock;
    private final AtomicInteger txnCounter = new AtomicInteger(0);

    public PaymentService(AccountStore accounts) {
        this(accounts, Clock.systemUTC());
    }

    private final Persistence persistence;

    public PaymentService(AccountStore accounts, Clock clock) {
        this(accounts, clock, Persistence.NONE);
    }

    /** Loads saved payments and carries on transaction numbering after the highest one. */
    public PaymentService(AccountStore accounts, Clock clock, Persistence persistence) {
        this.accounts = accounts;
        this.clock = clock;
        this.persistence = persistence;
        for (PaymentSession s : persistence.loadPayments()) {
            sessions.put(s.id(), s);
            if (s.transactionRef() != null) {
                String ref = s.transactionRef();
                try {
                    txnCounter.accumulateAndGet(Integer.parseInt(ref.substring(ref.lastIndexOf('-') + 1)), Math::max);
                } catch (RuntimeException ignored) {
                    // a reference in an unexpected format does not stop the app
                }
            }
        }
    }

    /** Every change goes through here: memory first, then the database. */
    private void put(PaymentSession s) {
        sessions.put(s.id(), s);
        persistence.savePayment(s);
    }

    /**
     * @param confirmedDuplicate true only after the customer has heard about a payment made
     *                           today and still says "yes, pay again"
     */
    public synchronized StartResult start(String accountId, BigDecimal amount, boolean confirmedDuplicate) {
        Instant now = clock.instant();
        Optional<PaymentSession> pending = history(accountId).stream()
            .filter(s -> s.status() == Status.WAITING_FOR_CUSTOMER)
            .filter(s -> Duration.between(s.createdAt(), now).compareTo(PENDING_REUSE_WINDOW) < 0)
            .findFirst();
        if (pending.isPresent()) {
            return new StartResult(StartOutcome.REUSED_PENDING, pending.get());
        }
        Optional<PaymentSession> recentPaid = history(accountId).stream()
            .filter(s -> s.status() == Status.PAID)
            .filter(s -> Duration.between(s.completedAt(), now).compareTo(DUPLICATE_WINDOW) < 0)
            .findFirst();
        if (recentPaid.isPresent() && !confirmedDuplicate) {
            return new StartResult(StartOutcome.POSSIBLE_DUPLICATE, recentPaid.get());
        }
        PaymentSession s = new PaymentSession("PAY-" + UUID.randomUUID().toString().substring(0, 8),
            accountId, amount, Status.WAITING_FOR_CUSTOMER, now, null, null);
        put(s);
        return new StartResult(StartOutcome.STARTED, s);
    }

    /**
     * Called by the payment provider when the customer has finished. Safe to call twice:
     * a session that is already PAID or FAILED is returned unchanged.
     */
    public synchronized Optional<PaymentSession> complete(String sessionId, boolean success) {
        PaymentSession s = sessions.get(sessionId);
        if (s == null) return Optional.empty();
        if (s.status() != Status.WAITING_FOR_CUSTOMER) return Optional.of(s); // idempotent
        Instant now = clock.instant();
        String ref = success ? newTransactionRef(now) : null;
        PaymentSession done = new PaymentSession(s.id(), s.accountId(), s.amount(),
            success ? Status.PAID : Status.FAILED, s.createdAt(), now, ref);
        put(done);
        if (success) accounts.markPaid(s.accountId(), s.amount());
        return Optional.of(done);
    }

    /**
     * Cancels payments still waiting for the customer, e.g. after the balance changed because a
     * duplicate charge was credited. Otherwise an old £85 payment could still be finished after
     * the bill dropped to £42.50. Returns how many were cancelled.
     */
    public synchronized int cancelWaiting(String accountId) {
        int n = 0;
        for (PaymentSession s : history(accountId)) {
            if (s.status() == Status.WAITING_FOR_CUSTOMER) {
                put(new PaymentSession(s.id(), s.accountId(), s.amount(),
                    Status.CANCELLED, s.createdAt(), clock.instant(), null));
                n++;
            }
        }
        return n;
    }

    /** Clears all payment sessions (demo reset between eval cases). */
    public synchronized void reset() {
        sessions.clear();
        persistence.deleteAllPayments();
    }

    public Optional<PaymentSession> find(String id) {
        return Optional.ofNullable(sessions.get(id));
    }

    /** This account's payments, newest first. */
    public List<PaymentSession> history(String accountId) {
        return sessions.values().stream()
            .filter(s -> s.accountId().equals(accountId))
            .sorted(Comparator.comparing(PaymentSession::createdAt).reversed())
            .toList();
    }

    private String newTransactionRef(Instant when) {
        String day = LocalDate.ofInstant(when, ZoneOffset.UTC).format(DateTimeFormatter.BASIC_ISO_DATE);
        return "TXN-" + day + "-" + String.format("%06d", txnCounter.incrementAndGet());
    }
}
