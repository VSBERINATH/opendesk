package com.opendesk.agent;

import com.opendesk.core.AccountStore;
import com.opendesk.core.TicketStore;
import com.opendesk.core.UntrustedText;
import java.util.stream.Collectors;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Read-only tools for STAFF, published over MCP (http://localhost:8080/sse).
 * A team member can ask Claude Desktop "what tickets are open?" and Claude calls these.
 * Read-only on purpose: an MCP client can look, but cannot refund or pay.
 */
@Component
public class McpStaffTools {

    private final AccountStore accounts;
    private final TicketStore tickets;

    public McpStaffTools(AccountStore accounts, TicketStore tickets) {
        this.accounts = accounts;
        this.tickets = tickets;
    }

    @Tool(description = "List all open support tickets: complaints, disputes, leaks, payment plans and human handoffs.")
    public String listTickets() {
        var all = tickets.all();
        if (all.isEmpty()) return "No tickets yet.";
        // customer words are labelled as untrusted data (defence against indirect prompt injection)
        return UntrustedText.NOTE + "\n" + all.stream()
            .map(t -> t.id() + " | " + t.kind() + " | account " + t.accountId() + " | " + UntrustedText.wrap(t.summary()))
            .collect(Collectors.joining("\n"));
    }

    @Tool(description = "Look up a customer account by account number (staff only).")
    public String lookUpAccount(@ToolParam(description = "Account number, for example 1001") String accountId) {
        return accounts.find(accountId)
            .map(a -> a.name() + " owes £" + a.balance() + ", due " + a.dueDate()
                + (a.onPaymentPlan() ? ", on a payment plan" : ""))
            .orElse("No account " + accountId);
    }
}
