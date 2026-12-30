package com.opendesk.agent;

import com.opendesk.core.AccountStore;
import com.opendesk.core.CustomerVerifier;
import com.opendesk.core.PaymentService;
import com.opendesk.core.TicketStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DEMO ONLY: puts the fake customers, payments, tickets and conversations back to the start,
 * so every eval case begins with the same data (one test can no longer change Tom's balance for the next).
 * Needs demo mode AND the staff key (StaffKeyFilter). Call notes are kept.
 */
@RestController
@RequestMapping("/api/demo")
public class DemoController {

    private final AccountStore accounts;
    private final PaymentService payments;
    private final TicketStore tickets;
    private final CustomerVerifier verifier;
    private final ConversationStore conversations;
    private final boolean demoMode;

    public DemoController(AccountStore accounts, PaymentService payments, TicketStore tickets,
                          CustomerVerifier verifier, ConversationStore conversations,
                          @Value("${opendesk.demo-mode:false}") boolean demoMode) {
        this.accounts = accounts;
        this.payments = payments;
        this.tickets = tickets;
        this.verifier = verifier;
        this.conversations = conversations;
        this.demoMode = demoMode;
    }

    @PostMapping("/reset")
    public ResponseEntity<String> reset() {
        if (!demoMode) return ResponseEntity.notFound().build();
        accounts.reset();
        payments.reset();
        tickets.reset();
        verifier.reset();
        conversations.clear();
        return ResponseEntity.ok("Demo data reset");
    }
}
