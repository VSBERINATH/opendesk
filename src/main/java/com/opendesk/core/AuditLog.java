package com.opendesk.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Notes for every call and chat: what the customer said, what the AI replied,
 * which tools ran and which tickets opened. Staff use it to check what happened;
 * it is evidence if a customer disputes something.
 *
 * Safety: only card-free text is ever written (the redactor runs first).
 * Each line of the file is one JSON record, so it is easy to search and to delete
 * a customer's records on request (UK GDPR).
 *
 * Retention (UK GDPR: keep personal data no longer than needed): notes older than
 * opendesk.audit-retention-days are dropped from memory and from the file, when the app
 * starts and then about once an hour while it runs.
 */
public class AuditLog {

    public record Entry(
        Instant time,
        String sessionId,
        String channel,
        String accountId,
        String customerText,
        String reply,
        List<String> intents,
        String mood,
        boolean handoff,
        List<String> toolsUsed,
        List<String> ticketIds,
        String paymentSessionId) {}

    private static final int MAX_IN_MEMORY = 5000;

    private static final Pattern TIME = Pattern.compile("\"time\"\\s*:\\s*\"([^\"]+)\"");
    private static final Duration PRUNE_EVERY = Duration.ofHours(1);

    private final List<Entry> entries = new ArrayList<>();
    private final Path file;
    private final Duration retention;
    private final Clock clock;
    private Instant lastPrune = Instant.EPOCH;

    /** @param file where to append JSON lines, or null to keep notes in memory only */
    public AuditLog(Path file) {
        this(file, 30, Clock.systemUTC());
    }

    /** @param retentionDays notes older than this many days are deleted (0 or less = keep forever) */
    public AuditLog(Path file, int retentionDays, Clock clock) {
        this.file = file;
        this.retention = retentionDays > 0 ? Duration.ofDays(retentionDays) : null;
        this.clock = clock;
        if (file != null && file.getParent() != null) {
            try {
                Files.createDirectories(file.getParent());
            } catch (IOException e) {
                throw new IllegalStateException("Cannot create audit folder " + file.getParent(), e);
            }
        }
        pruneOld();
    }

    /** Deletes notes older than the retention period, from memory and from the file. */
    public synchronized void pruneOld() {
        lastPrune = clock.instant();
        if (retention == null) return;
        Instant cutoff = clock.instant().minus(retention);
        entries.removeIf(e -> e.time().isBefore(cutoff));
        if (file == null || !Files.exists(file)) return;
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            List<String> keep = lines.stream().filter(l -> !olderThan(l, cutoff)).toList();
            if (keep.size() != lines.size()) {
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.write(tmp, keep, StandardCharsets.UTF_8);
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            System.err.println("Audit retention clean-up failed: " + ex.getMessage());
        }
    }

    private static boolean olderThan(String jsonLine, Instant cutoff) {
        Matcher m = TIME.matcher(jsonLine);
        if (!m.find()) return false;          // unknown line: keep it, a human can look
        try {
            return Instant.parse(m.group(1)).isBefore(cutoff);
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    public synchronized void record(Entry e) {
        if (clock.instant().isAfter(lastPrune.plus(PRUNE_EVERY))) pruneOld();
        entries.add(e);
        if (entries.size() > MAX_IN_MEMORY) entries.remove(0);
        if (file != null) {
            try {
                Files.writeString(file, toJson(e) + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ex) {
                // never lose the customer's answer because the log disk is full; just report it
                System.err.println("Audit write failed: " + ex.getMessage());
            }
        }
    }

    public synchronized List<Entry> forSession(String sessionId) {
        return entries.stream().filter(e -> e.sessionId().equals(sessionId)).toList();
    }

    public synchronized List<Entry> recent(int n) {
        int from = Math.max(0, entries.size() - n);
        return List.copyOf(entries.subList(from, entries.size()));
    }

    static String toJson(Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("time", e.time().toString());
        m.put("sessionId", e.sessionId());
        m.put("channel", e.channel());
        m.put("accountId", e.accountId());
        m.put("customerText", e.customerText());
        m.put("reply", e.reply());
        m.put("intents", e.intents());
        m.put("mood", e.mood());
        m.put("handoff", e.handoff());
        m.put("toolsUsed", e.toolsUsed());
        m.put("ticketIds", e.ticketIds());
        m.put("paymentSessionId", e.paymentSessionId());
        return MiniJson.write(m);
    }
}
