package com.opendesk.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Spots angry or vulnerable customers so a human can step in early.
 * Rules, not an LLM: the decision to escalate must be predictable and testable.
 */
public class MoodDetector {

    private static final Pattern REPEAT_CONTACT = Pattern.compile(
        "\\b(\\d+(st|nd|rd|th)|second|third|fourth|fifth) (time|call|message|email)\\b|\\b(again and again|keep (calling|asking|chasing)|already (called|asked|told)|still waiting|nobody (has )?(called|replied|got back))\\b",
        Pattern.CASE_INSENSITIVE);

    private static final Pattern ANGER = Pattern.compile(
        "\\b(furious|angry|fed up|sick of|ridiculous|unacceptable|disgusting|disgusted|useless|joke|worst|terrible|awful|outrageous|livid|appalling)\\b",
        Pattern.CASE_INSENSITIVE);

    private static final Pattern VULNERABLE = Pattern.compile(
        "\\b(can'?t afford|cannot afford|lost my job|redundan\\w*|universal credit|benefits|disab\\w*|carer|bereave\\w*|passed away|died|hospital|medical (condition|equipment)|dialysis|pregnant|elderly|struggling|in debt|no money|food bank)\\b",
        Pattern.CASE_INSENSITIVE);

    public MoodResult assess(String message) {
        List<String> reasons = new ArrayList<>();
        if (message == null || message.isBlank()) {
            return new MoodResult(false, false, 0, reasons);
        }
        int score = 0;
        if (REPEAT_CONTACT.matcher(message).find()) {
            score += 2;
            reasons.add("repeat contact");
        }
        if (ANGER.matcher(message).find()) {
            score += 2;
            reasons.add("angry words");
        }
        long exclamations = message.chars().filter(c -> c == '!').count();
        if (exclamations >= 2) {
            score += 1;
            reasons.add("multiple exclamation marks");
        }
        if (shoutingRatio(message) > 0.6) {
            score += 1;
            reasons.add("shouting (capital letters)");
        }
        boolean vulnerable = VULNERABLE.matcher(message).find();
        if (vulnerable) {
            reasons.add("possible vulnerability");
        }
        boolean angry = score >= 2;
        return new MoodResult(angry, vulnerable, score, reasons);
    }

    private static double shoutingRatio(String message) {
        int letters = 0, upper = 0;
        for (char c : message.toCharArray()) {
            if (Character.isLetter(c)) {
                letters++;
                if (Character.isUpperCase(c)) upper++;
            }
        }
        return letters < 12 ? 0 : (double) upper / letters;
    }

    public static String describe(MoodResult m) {
        if (m.angry() && m.vulnerable()) return "upset and possibly vulnerable";
        if (m.angry()) return "upset";
        if (m.vulnerable()) return "possibly vulnerable";
        return "calm";
    }

    /** Lower-case helper kept public for tests. */
    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
