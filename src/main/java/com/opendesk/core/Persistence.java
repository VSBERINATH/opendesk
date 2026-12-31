package com.opendesk.core;

import java.util.List;
import java.util.Set;

/**
 * Where the core saves its data so it survives a restart. The core only knows this interface;
 * the real database code (JPA + MySQL) lives in the agent layer. This is the "ports and adapters"
 * idea: business rules don't depend on the database, so they stay fast and easy to test.
 *
 * NONE keeps everything in memory only (used by unit tests and the plain-Java eval tools).
 */
public interface Persistence {

    List<Account> loadAccounts();
    Set<String> loadRefundedCharges();
    void saveAccount(Account account);
    void saveRefundedCharge(String chargeId);
    void deleteAllAccounts();

    List<TicketStore.Ticket> loadTickets();
    void saveTicket(TicketStore.Ticket ticket);
    void deleteAllTickets();

    List<PaymentService.PaymentSession> loadPayments();
    void savePayment(PaymentService.PaymentSession payment);
    void deleteAllPayments();

    /** Memory only: saves nothing, loads nothing. */
    Persistence NONE = new Persistence() {
        public List<Account> loadAccounts() { return List.of(); }
        public Set<String> loadRefundedCharges() { return Set.of(); }
        public void saveAccount(Account account) { }
        public void saveRefundedCharge(String chargeId) { }
        public void deleteAllAccounts() { }
        public List<TicketStore.Ticket> loadTickets() { return List.of(); }
        public void saveTicket(TicketStore.Ticket ticket) { }
        public void deleteAllTickets() { }
        public List<PaymentService.PaymentSession> loadPayments() { return List.of(); }
        public void savePayment(PaymentService.PaymentSession payment) { }
        public void deleteAllPayments() { }
    };
}
