package com.opendesk.agent.db;

import com.opendesk.core.Account;
import com.opendesk.core.PaymentService;
import com.opendesk.core.Persistence;
import com.opendesk.core.TicketStore;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database adapter for the core's Persistence port: turns core records into table rows
 * and back. The core never imports JPA, so swapping MySQL for PostgreSQL changes only settings.
 */
@Component
public class JpaPersistence implements Persistence {

    private final AccountRepository accounts;
    private final ChargeRepository charges;
    private final RefundRepository refunds;
    private final TicketRepository tickets;
    private final PaymentRepository payments;

    public JpaPersistence(AccountRepository accounts, ChargeRepository charges, RefundRepository refunds,
                          TicketRepository tickets, PaymentRepository payments) {
        this.accounts = accounts;
        this.charges = charges;
        this.refunds = refunds;
        this.tickets = tickets;
        this.payments = payments;
    }

    // ---------- accounts and charges

    @Override
    @Transactional(readOnly = true)
    public List<Account> loadAccounts() {
        return accounts.findAll().stream().map(a -> new Account(
            a.id, a.name, a.postcode, a.balance, a.dueDate,
            charges.findByAccountIdOrderByIdAsc(a.id).stream()
                .map(c -> new Account.Charge(c.id, c.date, c.amount, c.description))
                .toList(),
            a.onPaymentPlan)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> loadRefundedCharges() {
        Set<String> ids = new HashSet<>();
        refunds.findAll().forEach(r -> ids.add(r.chargeId));
        return ids;
    }

    @Override
    @Transactional
    public void saveAccount(Account a) {
        AccountRow row = accounts.findById(a.id()).orElseGet(AccountRow::new);
        row.id = a.id();
        row.name = a.name();
        row.postcode = a.postcode();
        row.balance = a.balance();
        row.dueDate = a.dueDate();
        row.onPaymentPlan = a.onPaymentPlan();
        accounts.save(row);
        for (Account.Charge c : a.recentCharges()) {
            ChargeRow cr = charges.findById(c.id()).orElseGet(ChargeRow::new);
            cr.id = c.id();
            cr.accountId = a.id();
            cr.date = c.date();
            cr.amount = c.amount();
            cr.description = c.description();
            charges.save(cr);
        }
    }

    @Override
    @Transactional
    public void saveRefundedCharge(String chargeId) {
        RefundRow r = new RefundRow();
        r.chargeId = chargeId;
        r.refundedAt = Instant.now();
        refunds.save(r);
    }

    @Override
    @Transactional
    public void deleteAllAccounts() {
        refunds.deleteAllInBatch();
        charges.deleteAllInBatch();
        accounts.deleteAllInBatch();
    }

    // ---------- tickets

    @Override
    @Transactional(readOnly = true)
    public List<TicketStore.Ticket> loadTickets() {
        return tickets.findAll().stream()
            .sorted((x, y) -> x.createdAt.compareTo(y.createdAt))
            .map(t -> new TicketStore.Ticket(t.id, TicketStore.Kind.valueOf(t.kind), t.accountId, t.summary, t.createdAt))
            .toList();
    }

    @Override
    @Transactional
    public void saveTicket(TicketStore.Ticket t) {
        TicketRow row = new TicketRow();
        row.id = t.id();
        row.kind = t.kind().name();
        row.accountId = t.accountId();
        String s = t.summary() == null ? "" : t.summary();
        row.summary = s.length() > 2000 ? s.substring(0, 2000) : s;
        row.createdAt = t.createdAt();
        tickets.save(row);
    }

    @Override
    @Transactional
    public void deleteAllTickets() {
        tickets.deleteAllInBatch();
    }

    // ---------- payments

    @Override
    @Transactional(readOnly = true)
    public List<PaymentService.PaymentSession> loadPayments() {
        return payments.findAll().stream().map(p -> new PaymentService.PaymentSession(
            p.id, p.accountId, p.amount, PaymentService.Status.valueOf(p.status),
            p.createdAt, p.completedAt, p.transactionRef)).toList();
    }

    @Override
    @Transactional
    public void savePayment(PaymentService.PaymentSession p) {
        PaymentRow row = payments.findById(p.id()).orElseGet(PaymentRow::new);
        row.id = p.id();
        row.accountId = p.accountId();
        row.amount = p.amount();
        row.status = p.status().name();
        row.createdAt = p.createdAt();
        row.completedAt = p.completedAt();
        row.transactionRef = p.transactionRef();
        payments.save(row);
    }

    @Override
    @Transactional
    public void deleteAllPayments() {
        payments.deleteAllInBatch();
    }
}
