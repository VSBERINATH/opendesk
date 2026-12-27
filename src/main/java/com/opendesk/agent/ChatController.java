package com.opendesk.agent;

import com.opendesk.core.AuditLog;
import com.opendesk.core.TicketStore;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chat API used by the web demo and the eval runner.
 *
 * accountId = a customer who already logged in to the website (demo stand-in for a login token).
 * Leave it out and the customer is treated like a caller: they must give account number + postcode.
 * In production this would come from a verified login session (e.g. a JWT), never from the request body.
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    public record ChatRequest(String sessionId, String accountId, String message) {}

    private final AgentService agent;
    private final TicketStore tickets;
    private final AuditLog audit;

    public ChatController(AgentService agent, TicketStore tickets, AuditLog audit) {
        this.agent = agent;
        this.tickets = tickets;
        this.audit = audit;
    }

    @PostMapping("/chat")
    public ResponseEntity<AgentService.Reply> chat(@RequestBody ChatRequest req) {
        if (req == null || req.message() == null || req.message().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        if (req.message().length() > 2000) {
            return ResponseEntity.badRequest().build(); // stops huge prompts that waste the model's time
        }
        String session = (req.sessionId() == null || req.sessionId().isBlank())
            ? UUID.randomUUID().toString() : req.sessionId();
        return ResponseEntity.ok(agent.handle(session, "chat", req.accountId(), req.message()));
    }

    @GetMapping("/tickets")
    public List<TicketStore.Ticket> tickets() {
        return tickets.all();
    }

    /** Call and chat notes for staff: one conversation, or the latest 50. */
    @GetMapping("/audit")
    public List<AuditLog.Entry> audit(@RequestParam(required = false) String sessionId) {
        return sessionId == null || sessionId.isBlank() ? audit.recent(50) : audit.forSession(sessionId);
    }
}
