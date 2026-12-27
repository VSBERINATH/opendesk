package com.opendesk.agent;

import com.opendesk.core.IntentType;
import com.opendesk.core.RuleIntentSplitter;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

/**
 * Asks the LLM which problems a message contains. Its answer is ADDED to the rule-based
 * intents, so it can only help: if the model fails or invents names, nothing is lost.
 */
@Component
public class LlmIntentSplitter {

    private static final Logger log = LoggerFactory.getLogger(LlmIntentSplitter.class);

    record IntentList(List<String> intents) {}

    private final ChatClient chat;
    private final String allowed = Arrays.stream(IntentType.values()).map(Enum::name).collect(Collectors.joining(", "));

    public LlmIntentSplitter(ChatClient.Builder builder) {
        this.chat = builder.build();
    }

    public Set<IntentType> split(String safeMessage) {
        try {
            IntentList result = chat.prompt()
                .system("You classify customer support messages for a water company. "
                    + "List EVERY separate problem in the message. Use only these names: " + allowed + ". "
                    + "Return JSON only.")
                .user(safeMessage)
                .call()
                .entity(IntentList.class);
            return RuleIntentSplitter.parseNames(result == null ? null : result.intents());
        } catch (Exception e) {
            log.warn("LLM intent split failed, using rules only: {}", e.getMessage());
            return Set.of();
        }
    }
}
