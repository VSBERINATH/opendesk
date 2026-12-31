package com.opendesk.agent;

import com.opendesk.core.AccountStore;
import com.opendesk.core.AuditLog;
import com.opendesk.core.CardRedactor;
import com.opendesk.core.CustomerVerifier;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import com.opendesk.core.MoodDetector;
import com.opendesk.core.PaymentService;
import com.opendesk.core.Persistence;
import com.opendesk.core.PolicyGuard;
import com.opendesk.core.RuleIntentSplitter;
import com.opendesk.core.TicketStore;
import com.opendesk.core.TurnAnalyzer;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires the plain-Java core into Spring. */
@Configuration
public class OpenDeskConfig {

    // The stores keep a fast in-memory copy and save every change through Persistence
    // (JpaPersistence -> MySQL), so accounts, tickets and payments survive a restart.

    @Bean
    AccountStore accountStore(Persistence persistence) {
        return new AccountStore(persistence);
    }

    @Bean
    TicketStore ticketStore(Persistence persistence) {
        return new TicketStore(persistence);
    }

    @Bean
    PaymentService paymentService(AccountStore accounts, Persistence persistence) {
        return new PaymentService(accounts, java.time.Clock.systemUTC(), persistence);
    }

    @Bean
    CustomerVerifier customerVerifier(AccountStore accounts) {
        return new CustomerVerifier(accounts);
    }

    /** Call and chat notes, appended as JSON lines (blank path = memory only). */
    @Bean
    AuditLog auditLog(@Value("${opendesk.audit-file:logs/audit.jsonl}") String file,
                      @Value("${opendesk.audit-retention-days:30}") int retentionDays) {
        return new AuditLog(file == null || file.isBlank() ? null : Path.of(file), retentionDays, java.time.Clock.systemUTC());
    }

    @Bean
    PolicyGuard policyGuard() {
        return new PolicyGuard();
    }

    @Bean
    CardRedactor cardRedactor() {
        return new CardRedactor();
    }

    @Bean
    TurnAnalyzer turnAnalyzer(CardRedactor redactor) {
        return new TurnAnalyzer(redactor, new RuleIntentSplitter(), new MoodDetector());
    }

    /** Tools published over MCP, for staff using Claude Desktop or another MCP client. */
    @Bean
    ToolCallbackProvider staffMcpTools(McpStaffTools tools) {
        return MethodToolCallbackProvider.builder().toolObjects(tools).build();
    }
}
