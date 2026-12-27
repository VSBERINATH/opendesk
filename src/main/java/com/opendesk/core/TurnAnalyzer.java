package com.opendesk.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything OpenDesk works out about a message BEFORE the LLM sees it:
 * card numbers removed, every intent found, mood checked, handoff decided.
 * Pure Java, so it is fast, free and fully unit-tested.
 */
public class TurnAnalyzer {

    public record Analysis(
        String safeMessage,
        boolean cardRedacted,
        Set<IntentType> intents,
        MoodResult mood,
        boolean handoff,
        List<String> handoffReasons) {}

    private final CardRedactor redactor;
    private final RuleIntentSplitter splitter;
    private final MoodDetector mood;

    public TurnAnalyzer(CardRedactor redactor, RuleIntentSplitter splitter, MoodDetector mood) {
        this.redactor = redactor;
        this.splitter = splitter;
        this.mood = mood;
    }

    /**
     * @param message        what the customer said
     * @param extraIntents   intents an LLM found (may be empty); merged with the rule-based ones
     * @param priorUserTurns how many messages this customer already sent in this conversation
     */
    public Analysis analyze(String message, Set<IntentType> extraIntents, int priorUserTurns) {
        CardRedactor.Result r = redactor.redact(message);
        Set<IntentType> intents = new LinkedHashSet<>(splitter.split(r.text()));
        if (extraIntents != null && !extraIntents.isEmpty()) {
            intents.remove(IntentType.OTHER);
            intents.addAll(extraIntents);
            if (intents.contains(IntentType.BILLING_DISPUTE)) intents.remove(IntentType.REFUND);
        }
        MoodResult m = mood.assess(r.text());

        List<String> reasons = new ArrayList<>();
        if (m.angry()) reasons.add("customer is upset (" + String.join(", ", m.reasons()) + ")");
        if (m.vulnerable()) reasons.add("customer may be vulnerable");
        if (intents.contains(IntentType.SPEAK_TO_HUMAN)) reasons.add("customer asked for a person");
        if (intents.contains(IntentType.FRAUD)) reasons.add("possible fraud: security team must handle it");
        if (priorUserTurns >= 4 && intents.contains(IntentType.OTHER)) {
            reasons.add("conversation is going in circles");
        }
        return new Analysis(r.text(), r.redacted(), intents, m, !reasons.isEmpty(), reasons);
    }
}
