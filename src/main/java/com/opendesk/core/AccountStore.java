package com.opendesk.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory fake customer accounts for the demo and the evals. Each customer is separate. */
public class AccountStore {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    public AccountStore() {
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
        accounts.put(a.id(), a);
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

    /** Finds two identical charges on the same day: a likely double charge. */
    public Optional<Account.Charge> findDuplicateCharge(String accountId) {
        return find(accountId).flatMap(a -> {
            List<Account.Charge> c = a.recentCharges();
            for (int i = 0; i < c.size(); i++) {
                for (int j = i + 1; j < c.size(); j++) {
                    if (c.get(i).date().equals(c.get(j).date())
                        && c.get(i).amount().compareTo(c.get(j).amount()) == 0) {
                        return Optional.of(c.get(j));
                    }
                }
            }
            return Optional.empty();
        });
    }

    public void setOnPaymentPlan(String id) {
        find(id).ifPresent(a -> accounts.put(id, a.withPaymentPlan()));
    }

    public void markPaid(String id, BigDecimal amount) {
        find(id).ifPresent(a -> accounts.put(id, a.withBalance(a.balance().subtract(amount).max(BigDecimal.ZERO))));
    }
}
