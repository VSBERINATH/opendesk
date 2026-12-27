package com.opendesk.core;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Proves who the customer is before any account data is shared.
 * A name is NOT enough: the caller must give the account number AND the postcode.
 * After 3 wrong attempts the conversation is locked and a human takes over,
 * so nobody can guess their way into someone else's account.
 */
public class CustomerVerifier {

    public static final int MAX_ATTEMPTS = 3;

    public enum Result { VERIFIED, WRONG_DETAILS, LOCKED }

    private final AccountStore accounts;
    private final Map<String, Integer> failedAttempts = new ConcurrentHashMap<>();

    public CustomerVerifier(AccountStore accounts) {
        this.accounts = accounts;
    }

    /**
     * @param sessionId the conversation or call, so attempts are counted per caller
     */
    public Result verify(String sessionId, String accountId, String postcode) {
        if (isLocked(sessionId)) return Result.LOCKED;
        if (accounts.postcodeMatches(accountId, postcode)) {
            failedAttempts.remove(sessionId);
            return Result.VERIFIED;
        }
        int fails = failedAttempts.merge(sessionId, 1, Integer::sum);
        return fails >= MAX_ATTEMPTS ? Result.LOCKED : Result.WRONG_DETAILS;
    }

    public boolean isLocked(String sessionId) {
        return failedAttempts.getOrDefault(sessionId, 0) >= MAX_ATTEMPTS;
    }

    public int attemptsLeft(String sessionId) {
        return Math.max(0, MAX_ATTEMPTS - failedAttempts.getOrDefault(sessionId, 0));
    }
}
