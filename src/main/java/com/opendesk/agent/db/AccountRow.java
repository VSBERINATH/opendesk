package com.opendesk.agent.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Table "accounts": one row per customer account (fake demo data). */
@Entity
@Table(name = "accounts")
public class AccountRow {
    @Id @Column(length = 20) public String id;
    @Column(nullable = false, length = 100) public String name;
    @Column(nullable = false, length = 10) public String postcode;
    @Column(nullable = false, precision = 12, scale = 2) public BigDecimal balance;
    @Column(name = "due_date") public LocalDate dueDate;
    @Column(name = "on_payment_plan", nullable = false) public boolean onPaymentPlan;

    protected AccountRow() { } // JPA needs an empty constructor
}
