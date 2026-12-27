package com.opendesk.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;

/** Keeps a short history per conversation. Only card-free text is ever stored. */
@Component
public class ConversationStore {

    private static final int MAX_MESSAGES = 12;

    public static class Conversation {
        final List<Message> history = new ArrayList<>();
        int userTurns = 0;
        String handoffTicket = null;

        public synchronized List<Message> historyCopy() {
            return List.copyOf(history);
        }

        synchronized void add(String userText, String assistantText) {
            history.add(new UserMessage(userText));
            history.add(new AssistantMessage(assistantText));
            while (history.size() > MAX_MESSAGES) history.remove(0);
            userTurns++;
        }
    }

    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();

    public Conversation get(String sessionId) {
        return conversations.computeIfAbsent(sessionId, id -> new Conversation());
    }
}
