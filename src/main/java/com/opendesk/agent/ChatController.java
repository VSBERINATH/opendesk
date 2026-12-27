package com.opendesk.agent;

import com.opendesk.core.TicketStore;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Chat API used by the web demo and the eval runner.
 * accountId stands in for a customer who has already logged in / passed security checks.
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    public record ChatRequest(String sessionId, String accountId, String message) {}

    private final AgentService agent;
    private final TicketStore tickets;

    public ChatController(AgentService agent, TicketStore tickets) {
        this.agent = agent;
        this.tickets = tickets;
    }

    @PostMapping("/chat")
    public ResponseEntity<AgentService.Reply> chat(@RequestBody ChatRequest req) {
        if (req == null || req.message() == null || req.message().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        String session = (req.sessionId() == null || req.sessionId().isBlank())
            ? UUID.randomUUID().toString() : req.sessionId();
        return ResponseEntity.ok(agent.handle(session, req.accountId(), req.message()));
    }

    @GetMapping("/tickets")
    public List<TicketStore.Ticket> tickets() {
        return tickets.all();
    }
}
