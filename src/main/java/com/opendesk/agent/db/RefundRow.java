package com.opendesk.agent.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Table "refunded_charges": a charge listed here can never be refunded again. */
@Entity
@Table(name = "refunded_charges")
public class RefundRow {
    @Id @Column(name = "charge_id", length = 20) public String chargeId;
    @Column(name = "refunded_at", nullable = false) public Instant refundedAt;

    protected RefundRow() { }
}
