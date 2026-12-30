package com.opendesk.agent;

import com.opendesk.core.AuditLog;
import com.opendesk.core.RateLimiter;
import com.opendesk.core.TicketStore;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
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
 *
 * /api/tickets and /api/audit are staff-only: StaffKeyFilter requires the X-Staff-Key header.
 */
@RestController
@RequestMapping("/api")
public class ChatController {

    public record ChatRequest(String sessionId, String accountId, String message) {}

    private final AgentService agent;
    private final TicketStore tickets;
    private final AuditLog audit;

    private final RateLimiter limiter;
    private final boolean demoMode;

    /** A chat session id must look random and long, and may never be a phone call's id. */
    private static final java.util.regex.Pattern SESSION_ID = java.util.regex.Pattern.compile("[A-Za-z0-9-]{16,100}");

    public ChatController(AgentService agent, TicketStore tickets, AuditLog audit,
                          @Value("${opendesk.rate-limit-per-minute:20}") int perMinute,
                          @Value("${opendesk.demo-mode:false}") boolean demoMode) {
        this.demoMode = demoMode;
        this.agent = agent;
        this.tickets = tickets;
        this.audit = audit;
        this.limiter = new RateLimiter(perMinute, Duration.ofMinutes(1), Clock.systemUTC());
    }

    @PostMapping("/chat")
    public ResponseEntity<AgentService.Reply> chat(@RequestBody ChatRequest req, HttpServletRequest http) {
        if (!limiter.allow(http.getRemoteAddr())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).build(); // 429: slow down
        }
        if (req == null || req.message() == null || req.message().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        if (req.message().length() > 2000) {
            return ResponseEntity.badRequest().build(); // stops huge prompts that waste the model's time
        }
        String id = req.sessionId();
        boolean usable = id != null && SESSION_ID.matcher(id).matches() && !id.startsWith("call-");
        String session = usable ? id : UUID.randomUUID().toString();
        // Without real login, only demo mode may trust the accountId sent by the page.
        // Outside demo mode every chat customer verifies with account number + postcode, like a caller.
        String loggedIn = demoMode ? req.accountId() : null;
        try {
            return ResponseEntity.ok(agent.handle(session, "chat", loggedIn, req.message()));
        } catch (AgentService.SessionMismatchException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build(); // 409: this conversation is someone else's
        }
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
