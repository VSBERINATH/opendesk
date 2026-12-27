package com.opendesk.agent;

import com.opendesk.core.AccountStore;
import com.opendesk.core.CardRedactor;
import com.opendesk.core.MoodDetector;
import com.opendesk.core.PaymentService;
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

    @Bean
    AccountStore accountStore() {
        return new AccountStore();
    }

    @Bean
    TicketStore ticketStore() {
        return new TicketStore();
    }

    @Bean
    PaymentService paymentService(AccountStore accounts) {
        return new PaymentService(accounts);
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
