package com.opendesk.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory fake customer accounts for the demo and the evals. Each customer is separate. */
public class AccountStore {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final Set<String> refundedCharges = ConcurrentHashMap.newKeySet();

    private final Persistence persistence;

    public AccountStore() {
        this(Persistence.NONE);
    }

    /** Loads saved accounts; on a fresh database, creates the fake demo customers. */
    public AccountStore(Persistence persistence) {
        this.persistence = persistence;
        List<Account> saved = persistence.loadAccounts();
        if (saved.isEmpty()) {
            reset();
        } else {
            saved.forEach(a -> accounts.put(a.id(), a));
            refundedCharges.addAll(persistence.loadRefundedCharges());
        }
    }

    /** Puts the fake demo customers back to their starting state (used between eval cases). */
    public synchronized void reset() {
        accounts.clear();
        refundedCharges.clear();
        persistence.deleteAllAccounts();
        LocalDate due = LocalDate.of(2027, 1, 15);
        add(new Account("1001", "Priya Shah", "TQ1 1AA", new BigDecimal("42.50"), due,
            List.of(new Account.Charge("C-1", LocalDate.of(2026, 12, 1), new BigDecimal("42.50"), "December water bill")),
            false));
        add(new Account("1002", "Tom Evans", "TQ2 2BB", new BigDecimal("85.00"), due,
            List.of(
                new Account.Charge("C-2", LocalDate.of(2026, 12, 3), new BigDecimal("42.50"), "December water bill"),
                new Account.Charge("C-3", LocalDate.of(2026, 12, 3), new BigDecimal("42.50"), "December water bill")),
            false));
        add(new Account("1003", "Grace Okafor", "EX1 3CC", new BigDecimal("310.00"), due,
            List.of(new Account.Charge("C-4", LocalDate.of(2026, 12, 2), new BigDecimal("310.00"), "Quarterly water bill")),
            false));
        add(new Account("1004", "Sam Patel", "EX4 4DD", new BigDecimal("0.00"), due, List.of(), true));
    }

    private void add(Account a) {
        put(a);
    }

    /** Every change goes through here: memory first, then the database. */
    private void put(Account a) {
        accounts.put(a.id(), a);
        persistence.saveAccount(a);
    }

    public Optional<Account> find(String id) {
        return Optional.ofNullable(id == null ? null : accounts.get(id.trim()));
    }

    /** True only if the account exists AND the postcode matches (spaces and case ignored). */
    public boolean postcodeMatches(String accountId, String postcode) {
        return find(accountId)
            .map(a -> normalise(a.postcode()).equals(normalise(postcode)))
            .orElse(false);
    }

    static String normalise(String postcode) {
        return postcode == null ? "" : postcode.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    /**
     * Finds a likely double charge: same day, same amount AND same bill description.
     * (Two different bills of the same amount on one day, e.g. two properties, are not a duplicate.)
     * A charge that was already refunded is never returned again, so a refund cannot happen twice.
     */
    public Optional<Account.Charge> findDuplicateCharge(String accountId) {
        return find(accountId).flatMap(a -> {
            List<Account.Charge> c = a.recentCharges();
            for (int i = 0; i < c.size(); i++) {
                for (int j = i + 1; j < c.size(); j++) {
                    Account.Charge x = c.get(i), y = c.get(j);
                    if (x.date().equals(y.date())
                        && x.amount().compareTo(y.amount()) == 0
                        && x.description().equalsIgnoreCase(y.description())
                        && !refundedCharges.contains(y.id())) {
                        return Optional.of(y);
                    }
                }
            }
            return Optional.empty();
        });
    }

    /** Records that a charge was refunded. Returns false if it was already refunded (no second refund). */
    public boolean markRefunded(String chargeId) {
        boolean first = refundedCharges.add(chargeId);
        if (first) persistence.saveRefundedCharge(chargeId);
        return first;
    }

    /**
     * One simple rule for a confirmed duplicate charge: it was a billing error, so it is
     * taken off what the customer owes (a credit on the bill). Only the part of it the customer
     * has ALREADY PAID (credit bigger than the balance) goes back to the original payment method.
     * This way a customer who disputes and pays in the same call never pays for the duplicate.
     *
     * @return the amount to refund to the original payment method (zero if all of it was credited)
     */
    public BigDecimal creditDuplicate(String accountId, BigDecimal amount) {
        BigDecimal[] toCard = { BigDecimal.ZERO };
        Account updated = accounts.computeIfPresent(accountId.trim(), (id, a) -> {
            BigDecimal newBalance = a.balance().subtract(amount);
            if (newBalance.signum() < 0) {
                toCard[0] = newBalance.negate();
                newBalance = BigDecimal.ZERO;
            }
            return a.withBalance(newBalance);
        });
        if (updated != null) persistence.saveAccount(updated);
        return toCard[0];
    }

    public void setOnPaymentPlan(String id) {
        find(id).ifPresent(a -> put(a.withPaymentPlan()));
    }

    public void markPaid(String id, BigDecimal amount) {
        find(id).ifPresent(a -> put(a.withBalance(a.balance().subtract(amount).max(BigDecimal.ZERO))));
    }
}
