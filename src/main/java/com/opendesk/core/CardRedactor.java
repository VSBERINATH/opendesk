package com.opendesk.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Removes card numbers from text before it reaches the LLM, the logs or the transcript.
 * A customer may still read their card out or type it in chat: we never let the AI see it.
 */
public class CardRedactor {

    // 13 to 19 digits, allowing spaces or dashes between groups
    private static final Pattern CANDIDATE = Pattern.compile("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)");
    // a 3 or 4 digit code next to the words "cvv", "cvc" or "security code"
    private static final Pattern CVV = Pattern.compile(
        "\\b(cvv|cvc|security code|card code)\\b\\s*(is|:)?\\s*\\d{3,4}\\b", Pattern.CASE_INSENSITIVE);

    public record Result(String text, boolean redacted) {}

    public Result redact(String input) {
        if (input == null) return new Result(null, false);
        boolean changed = false;
        StringBuilder out = new StringBuilder();
        Matcher m = CANDIDATE.matcher(input);
        int last = 0;
        while (m.find()) {
            String digits = m.group().replaceAll("[^0-9]", "");
            if (digits.length() >= 13 && digits.length() <= 19 && luhnValid(digits)) {
                out.append(input, last, m.start()).append("[CARD REMOVED]");
                last = m.end();
                changed = true;
            }
        }
        out.append(input.substring(last));
        String text = out.toString();
        Matcher c = CVV.matcher(text);
        if (c.find()) {
            text = c.replaceAll("[SECURITY CODE REMOVED]");
            changed = true;
        }
        return new Result(text, changed);
    }

    /** The checksum every real card number passes. */
    public static boolean luhnValid(String digits) {
        int sum = 0;
        boolean doubleIt = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int d = digits.charAt(i) - '0';
            if (d < 0 || d > 9) return false;
            if (doubleIt) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            doubleIt = !doubleIt;
        }
        return sum % 10 == 0;
    }
}
