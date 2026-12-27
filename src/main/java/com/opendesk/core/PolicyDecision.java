package com.opendesk.core;

/** Outcome of a policy check. */
public record PolicyDecision(Outcome outcome, String reason) {

    public enum Outcome { ALLOW, DENY, NEEDS_HUMAN }

    public static PolicyDecision allow() {
        return new PolicyDecision(Outcome.ALLOW, "");
    }

    public static PolicyDecision deny(String reason) {
        return new PolicyDecision(Outcome.DENY, reason);
    }

    public static PolicyDecision needsHuman(String reason) {
        return new PolicyDecision(Outcome.NEEDS_HUMAN, reason);
    }

    public boolean allowed() {
        return outcome == Outcome.ALLOW;
    }
}
