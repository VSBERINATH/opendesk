package com.opendesk.core;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Complaints, leak reports and human handoffs, with an audit trail. */
public class TicketStore {

    public enum Kind { COMPLAINT, BILLING_DISPUTE, LEAK, PAYMENT_PLAN, HUMAN_HANDOFF, REFUND_APPROVAL, FRAUD }

    public record Ticket(String id, Kind kind, String accountId, String summary, Instant createdAt) {}

    private final List<Ticket> tickets = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger counter = new AtomicInteger(100);
    private final Map<String, Ticket> byKey = new ConcurrentHashMap<>();
    private final Persistence persistence;

    public TicketStore() {
        this(Persistence.NONE);
    }

    /** Loads saved tickets and carries on numbering after the highest one. */
    public TicketStore(Persistence persistence) {
        this.persistence = persistence;
        for (Ticket t : persistence.loadTickets()) {
            tickets.add(t);
            counter.accumulateAndGet(number(t.id()), Math::max);
        }
    }

    private static int number(String id) {
        try {
            return Integer.parseInt(id.substring(id.indexOf('-') + 1));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * Opens a ticket only once per key (for example "HUM:" + conversation id), so a customer who
     * asks for a person three times gets one ticket, not three. Returns the existing one if there is one.
     */
    public Ticket openOnce(String key, Kind kind, String accountId, String summary) {
        return byKey.computeIfAbsent(key, k -> open(kind, accountId, summary));
    }

    /** Clears all tickets (demo reset between eval cases). Numbers keep counting up. */
    public void reset() {
        tickets.clear();
        byKey.clear();
        persistence.deleteAllTickets();
    }

    public Ticket open(Kind kind, String accountId, String summary) {
        String prefix = switch (kind) {
            case COMPLAINT -> "CMP";
            case BILLING_DISPUTE -> "BIL";
            case LEAK -> "LEK";
            case PAYMENT_PLAN -> "PLN";
            case HUMAN_HANDOFF -> "HUM";
            case REFUND_APPROVAL -> "REF";
            case FRAUD -> "FRD";
        };
        Ticket t = new Ticket(prefix + "-" + counter.incrementAndGet(), kind, accountId, summary, Instant.now());
        tickets.add(t);
        persistence.saveTicket(t);
        return t;
    }

    public List<Ticket> all() {
        synchronized (tickets) {
            return List.copyOf(tickets);
        }
    }
}
