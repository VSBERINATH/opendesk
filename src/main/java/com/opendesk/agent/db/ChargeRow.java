package com.opendesk.agent.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Table "charges": the recent charges on each account. */
@Entity
@Table(name = "charges", indexes = @Index(name = "idx_charges_account", columnList = "account_id"))
public class ChargeRow {
    @Id @Column(length = 20) public String id;
    @Column(name = "account_id", nullable = false, length = 20) public String accountId;
    @Column(name = "charge_date", nullable = false) public LocalDate date;
    @Column(nullable = false, precision = 12, scale = 2) public BigDecimal amount;
    @Column(nullable = false, length = 200) public String description;

    protected ChargeRow() { }
}
