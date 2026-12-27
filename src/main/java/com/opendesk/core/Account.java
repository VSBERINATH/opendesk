package com.opendesk.core;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** A customer account. All data in this project is fake. */
public record Account(
    String id,
    String name,
    BigDecimal balance,
    LocalDate dueDate,
    List<Charge> recentCharges,
    boolean onPaymentPlan) {

    public record Charge(String id, LocalDate date, BigDecimal amount, String description) {}
}
