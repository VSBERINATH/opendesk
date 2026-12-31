package com.opendesk.agent.db;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Table "tickets": complaints, leaks, disputes, fraud reports and handoffs for staff. */
@Entity
@Table(name = "tickets")
public class TicketRow {
    @Id @Column(length = 20) public String id;
    @Column(nullable = false, length = 30) public String kind;
    @Column(name = "account_id", length = 20) public String accountId;
    @Column(nullable = false, length = 2000) public String summary;
    @Column(name = "created_at", nullable = false) public Instant createdAt;

    protected TicketRow() { }
}
