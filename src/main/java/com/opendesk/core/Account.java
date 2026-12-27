package com.opendesk.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * One customer's account. Every customer has their own account number and postcode;
 * both are needed to prove who is calling. All data in this project is fake.
 */
public record Account(
    String id,
    String name,
    String postcode,
    BigDecimal balance,
    LocalDate dueDate,
    List<Charge> recentCharges,
    boolean onPaymentPlan) {

    public record Charge(String id, LocalDate date, BigDecimal amount, String description) {}

    Account withBalance(BigDecimal newBalance) {
        return new Account(id, name, postcode, newBalance, dueDate, recentCharges, onPaymentPlan);
    }

    Account withPaymentPlan() {
        return new Account(id, name, postcode, balance, dueDate, recentCharges, true);
    }
}
