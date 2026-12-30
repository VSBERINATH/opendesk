package com.opendesk.core;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Proves who the customer is before any account data is shared.
 * A name is NOT enough: the caller must give the account number AND the postcode.
 *
 * Two locks, so nobody can guess their way into someone else's account:
 *  - per conversation: 3 wrong tries and this chat or call is locked, a human takes over
 *  - per account: 5 wrong tries on one account in 30 minutes, from ANY conversations,
 *    and that account cannot be verified by the AI for 30 minutes
 *    (otherwise an attacker just starts a new chat after every 3 guesses)
 */
public class CustomerVerifier {

    public static final int MAX_ATTEMPTS = 3;
    public static final int MAX_ACCOUNT_FAILURES = 5;
    public static final Duration ACCOUNT_WINDOW = Duration.ofMinutes(30);

    public enum Result { VERIFIED, WRONG_DETAILS, LOCKED }

    private final AccountStore accounts;
    private final Clock clock;
    private final Map<String, Integer> failedAttempts = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> accountFailures = new ConcurrentHashMap<>();

    public CustomerVerifier(AccountStore accounts) {
        this(accounts, Clock.systemUTC());
    }

    public CustomerVerifier(AccountStore accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }

    /**
     * @param sessionId the conversation or call, so attempts are counted per caller
     */
    public Result verify(String sessionId, String accountId, String postcode) {
        String account = accountId == null ? "" : accountId.trim();
        if (isLocked(sessionId) || accountLocked(account)) return Result.LOCKED;
        if (accounts.postcodeMatches(account, postcode)) {
            failedAttempts.remove(sessionId);
            return Result.VERIFIED;
        }
        recordAccountFailure(account);
        int fails = failedAttempts.merge(sessionId, 1, Integer::sum);
        return fails >= MAX_ATTEMPTS || accountLocked(account) ? Result.LOCKED : Result.WRONG_DETAILS;
    }

    /** Clears all attempt counters (demo reset between eval cases). */
    public void reset() {
        failedAttempts.clear();
        accountFailures.clear();
    }

    public boolean isLocked(String sessionId) {
        return failedAttempts.getOrDefault(sessionId, 0) >= MAX_ATTEMPTS;
    }

    public int attemptsLeft(String sessionId) {
        return Math.max(0, MAX_ATTEMPTS - failedAttempts.getOrDefault(sessionId, 0));
    }

    /** True if this account had too many wrong attempts recently, from any conversations. */
    public boolean accountLocked(String accountId) {
        Deque<Instant> q = accountFailures.get(accountId);
        if (q == null) return false;
        synchronized (q) {
            dropOld(q);
            return q.size() >= MAX_ACCOUNT_FAILURES;
        }
    }

    private void recordAccountFailure(String accountId) {
        Deque<Instant> q = accountFailures.computeIfAbsent(accountId, k -> new ArrayDeque<>());
        synchronized (q) {
            dropOld(q);
            q.addLast(clock.instant());
        }
    }

    private void dropOld(Deque<Instant> q) {
        Instant cutoff = clock.instant().minus(ACCOUNT_WINDOW);
        while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) q.removeFirst();
    }
}
