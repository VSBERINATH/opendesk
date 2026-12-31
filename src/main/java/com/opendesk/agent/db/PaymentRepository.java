package com.opendesk.agent.db;

import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data writes the SQL for this at start-up (save, findAll, deleteAll...). */
public interface PaymentRepository extends JpaRepository<PaymentRow, String> { }
