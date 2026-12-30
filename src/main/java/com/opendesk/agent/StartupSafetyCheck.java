package com.opendesk.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Refuses to start with unsafe settings outside demo mode, instead of running with them quietly.
 * Demo mode is for a laptop demo with fake data; anything else must set real secrets.
 */
@Component
public class StartupSafetyCheck {

    private static final Logger log = LoggerFactory.getLogger(StartupSafetyCheck.class);

    public StartupSafetyCheck(@Value("${opendesk.demo-mode:false}") boolean demoMode,
                              @Value("${opendesk.staff-api-key:}") String staffKey) {
        String problem = problem(demoMode, staffKey);
        if (problem != null) throw new IllegalStateException(problem);
        if (demoMode) {
            log.warn("DEMO MODE: fake data, the page's accountId is trusted, the payment simulator is on. Never use with real customers.");
        }
    }

    /** @return why the settings are unsafe, or null if they are fine */
    static String problem(boolean demoMode, String staffKey) {
        if (demoMode) return null;
        if (staffKey == null || staffKey.isBlank() || "demo-staff-key".equals(staffKey) || staffKey.length() < 16) {
            return "Unsafe settings: set OPENDESK_STAFF_KEY to a random secret of 16+ characters, or run in demo mode (OPENDESK_DEMO_MODE=true).";
        }
        return null;
    }
}
