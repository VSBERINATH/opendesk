package com.opendesk.agent.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

/** Table "payments": every secure payment session and how it ended. No card data is ever stored. */
@Entity
@Table(name = "payments", indexes = @Index(name = "idx_payments_account", columnList = "account_id"))
public class PaymentRow {
    @Id @Column(length = 20) public String id;
    @Column(name = "account_id", nullable = false, length = 20) public String accountId;
    @Column(nullable = false, precision = 12, scale = 2) public BigDecimal amount;
    @Column(nullable = false, length = 30) public String status;
    @Column(name = "created_at", nullable = false) public Instant createdAt;
    @Column(name = "completed_at") public Instant completedAt;
    @Column(name = "transaction_ref", length = 40, unique = true) public String transactionRef;

    protected PaymentRow() { }
}
