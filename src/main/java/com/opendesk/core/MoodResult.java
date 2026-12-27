package com.opendesk.core;

import java.util.List;

/** Result of the mood check: angry and vulnerable customers go to a human early. */
public record MoodResult(boolean angry, boolean vulnerable, int score, List<String> reasons) {

    public boolean needsHuman() {
        return angry || vulnerable;
    }
}
