package com.opendesk.agent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;

/**
 * Keeps a short history per conversation, plus who is verified in it.
 * Only card-free text is stored. Conversations idle for 30 minutes are forgotten,
 * so memory does not grow forever and a verified session cannot be reused later.
 */
@Component
public class ConversationStore {

    private static final int MAX_MESSAGES = 12;
    private static final Duration IDLE_EXPIRY = Duration.ofMinutes(30);

    public static class Conversation {
        final List<Message> history = new ArrayList<>();
        int userTurns = 0;
        String handoffTicket = null;
        String fraudTicket = null;
        boolean paymentPlanDiscussed = false;
        volatile String verifiedAccountId = null;
        volatile Instant lastActive = Instant.now();

        public synchronized List<Message> historyCopy() {
            return List.copyOf(history);
        }

        synchronized void add(String userText, String assistantText) {
            history.add(new UserMessage(userText));
            history.add(new AssistantMessage(assistantText));
            while (history.size() > MAX_MESSAGES) history.remove(0);
            userTurns++;
            lastActive = Instant.now();
        }
    }

    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();

    /** Forgets every conversation (demo reset between eval cases). */
    public void clear() {
        conversations.clear();
    }

    public Conversation get(String sessionId) {
        Instant cutoff = Instant.now().minus(IDLE_EXPIRY);
        conversations.entrySet().removeIf(e -> e.getValue().lastActive.isBefore(cutoff));
        Conversation c = conversations.computeIfAbsent(sessionId, id -> new Conversation());
        c.lastActive = Instant.now();
        return c;
    }
}
