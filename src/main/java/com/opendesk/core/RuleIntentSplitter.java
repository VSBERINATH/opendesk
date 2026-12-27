package com.opendesk.core;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Splits one customer message into every problem it contains, using keyword rules.
 * Fast, free and predictable. The LLM splitter adds to this; it never replaces it,
 * so a mixed message can't lose an intent just because the model missed it.
 */
public class RuleIntentSplitter {

    private record Rule(IntentType type, Pattern pattern) {}

    private static Rule rule(IntentType type, String regex) {
        return new Rule(type, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }

    private static final Rule[] RULES = {
        rule(IntentType.CHECK_BALANCE, "\\b(balance|do i owe|amount due|outstanding|due date|when is (my )?(bill|payment) due)\\b"),
        rule(IntentType.PAY_BILL, "\\b(pay|paying|make a payment|settle)\\b.*\\b(bill|balance|account|it)\\b|\\bpay (my )?bill\\b"),
        rule(IntentType.PAYMENT_STATUS, "\\b(already paid|i paid|i'?ve paid|i have paid|paid (it|this|my bill|already)|payment (is )?(not|hasn'?t|isn'?t) (showing|gone through|reflected|showing up)|not reflect\\w*|did (my|the) payment go through|payment status|where is my payment)\\b"),
        rule(IntentType.FRAUD, "\\b(fraud\\w*|scam\\w*|unauthori[sz]ed|stolen card|didn'?t make (this|that) payment|i did not make (this|that) payment|not me who paid|someone (else )?used my card|hacked)\\b"),
        rule(IntentType.BILLING_DISPUTE, "\\b(charged (me )?twice|double charge|charged twice|overcharg\\w*|wrong (bill|amount|charge)|incorrect (bill|charge)|billing error)\\b"),
        rule(IntentType.REFUND, "\\b(refund|money back|reimburse\\w*)\\b"),
        rule(IntentType.REPORT_LEAK, "\\b(leak\\w*|burst (pipe|main)|no water|water (is )?(coming|pouring)|water (has been |is )?off|supply (has )?(stopped|been cut off|cut off)|low (water )?pressure|flood\\w*)\\b"),
        rule(IntentType.PAYMENT_PLAN, "\\b(payment plan|instal+ments?|can'?t afford|cannot afford|struggling to pay|spread the cost|pay (it )?monthly)\\b"),
        rule(IntentType.COMPLAINT, "\\b(complain\\w*|unacceptable|terrible service|disgusted|formal complaint|ombudsman)\\b"),
        rule(IntentType.SPEAK_TO_HUMAN, "\\b(real person|human|speak to (someone|an agent|a person)|manager|agent please)\\b"),
    };

    public Set<IntentType> split(String message) {
        Set<IntentType> found = new LinkedHashSet<>();
        if (message == null || message.isBlank()) {
            found.add(IntentType.OTHER);
            return found;
        }
        String text = message.toLowerCase(Locale.ROOT);
        for (Rule r : RULES) {
            if (r.pattern().matcher(text).find()) {
                found.add(r.type());
            }
        }
        // "refund for the double charge" is one dispute, not two separate problems
        if (found.contains(IntentType.BILLING_DISPUTE)) {
            found.remove(IntentType.REFUND);
        }
        if (found.isEmpty()) {
            found.add(IntentType.OTHER);
        }
        return found;
    }

    /** Parses intent names an LLM returned, ignoring anything it made up. */
    public static Set<IntentType> parseNames(Iterable<String> names) {
        Set<IntentType> out = EnumSet.noneOf(IntentType.class);
        if (names == null) return out;
        for (String n : names) {
            if (n == null) continue;
            String key = n.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
            try {
                out.add(IntentType.valueOf(key));
            } catch (IllegalArgumentException ignored) {
                // the model invented an intent name: drop it
            }
        }
        return out;
    }
}
