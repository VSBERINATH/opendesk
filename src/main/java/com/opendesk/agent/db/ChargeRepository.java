package com.opendesk.agent.db;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Spring Data builds this query from the method name: WHERE account_id = ? ORDER BY id. */
public interface ChargeRepository extends JpaRepository<ChargeRow, String> {
    List<ChargeRow> findByAccountIdOrderByIdAsc(String accountId);
}
