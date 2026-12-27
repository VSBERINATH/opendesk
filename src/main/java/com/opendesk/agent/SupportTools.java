package com.opendesk.agent;

import com.opendesk.core.Account;
import com.opendesk.core.AccountStore;
import com.opendesk.core.PaymentService;
import com.opendesk.core.PolicyDecision;
import com.opendesk.core.PolicyGuard;
import com.opendesk.core.TicketStore;
import com.opendesk.core.TurnState;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * The actions the AI agent may take for the customer.
 *
 * Security design: no tool takes an account number from the model. The account
 * always comes from the verified session (ToolContext), so a prompt like
 * "show me account 1002" cannot reach another customer's data.
 */
@Component
public class SupportTools {

    public static final String TURN_KEY = "turn";

    private final AccountStore accounts;
    private final TicketStore tickets;
    private final PaymentService payments;
    private final PolicyGuard policy;

    public SupportTools(AccountStore accounts, TicketStore tickets, PaymentService payments, PolicyGuard policy) {
        this.accounts = accounts;
        this.tickets = tickets;
        this.payments = payments;
        this.policy = policy;
    }

    @Tool(description = "Get the verified customer's account summary: amount owed, due date and payment plan status.")
    public String getAccountSummary(ToolContext ctx) {
        TurnState turn = turn(ctx, "getAccountSummary");
        Optional<Account> acc = verifiedAccount(turn);
        if (acc.isEmpty()) return notVerified();
        Account a = acc.get();
        return "Account holder: " + a.name()
            + ". Amount owed: £" + a.balance()
            + ". Due date: " + a.dueDate()
            + ". On a payment plan: " + (a.onPaymentPlan() ? "yes" : "no") + ".";
    }

    @Tool(description = "List the verified customer's recent charges and say if any look like a double charge.")
    public String checkRecentCharges(ToolContext ctx) {
        TurnState turn = turn(ctx, "checkRecentCharges");
        Optional<Account> acc = verifiedAccount(turn);
        if (acc.isEmpty()) return notVerified();
        StringBuilder sb = new StringBuilder("Recent charges: ");
        for (Account.Charge c : acc.get().recentCharges()) {
            sb.append(c.date()).append(" £").append(c.amount()).append(" (").append(c.description()).append("); ");
        }
        if (acc.get().recentCharges().isEmpty()) sb.append("none. ");
        accounts.findDuplicateCharge(turn.accountId()).ifPresentOrElse(
            d -> sb.append("A duplicate charge of £").append(d.amount()).append(" on ").append(d.date()).append(" was found."),
            () -> sb.append("No duplicate charges found."));
        return sb.toString();
    }

    @Tool(description = "Open a billing dispute, for example a double charge or a wrong bill. Refunds a confirmed duplicate charge if policy allows.")
    public String openBillingDispute(
        @ToolParam(description = "Short description of the billing problem in the customer's words") String description,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "openBillingDispute");
        if (verifiedAccount(turn).isEmpty()) return notVerified();
        TicketStore.Ticket t = tickets.open(TicketStore.Kind.BILLING_DISPUTE, turn.accountId(), description);
        turn.ticketOpened(t.id());
        Optional<Account.Charge> dup = accounts.findDuplicateCharge(turn.accountId());
        if (dup.isEmpty()) {
            return "Dispute " + t.id() + " opened. No duplicate charge was found automatically, so the billing team will review it within 5 working days.";
        }
        BigDecimal amount = dup.get().amount();
        PolicyDecision d = policy.checkRefund(amount);
        if (d.outcome() == PolicyDecision.Outcome.NEEDS_HUMAN) {
            TicketStore.Ticket r = tickets.open(TicketStore.Kind.REFUND_APPROVAL, turn.accountId(), "Refund £" + amount + " for duplicate charge");
            turn.ticketOpened(r.id());
            return "Dispute " + t.id() + " opened. Duplicate charge of £" + amount + " confirmed. " + d.reason() + " Approval request " + r.id() + " sent to the team.";
        }
        if (!d.allowed()) {
            return "Dispute " + t.id() + " opened. " + d.reason();
        }
        return "Dispute " + t.id() + " opened. Duplicate charge of £" + amount + " confirmed and refunded. It will reach the customer in 3 to 5 working days.";
    }

    @Tool(description = "Start a secure card payment. The customer types the card on their keypad or the payment page. Never ask the customer to say or type card numbers in the conversation.")
    public String startSecurePayment(
        @ToolParam(description = "Amount in pounds to pay. Use 0 to pay the full amount owed.") double amount,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "startSecurePayment");
        Optional<Account> acc = verifiedAccount(turn);
        if (acc.isEmpty()) return notVerified();
        BigDecimal value = amount <= 0 ? acc.get().balance() : BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
        PolicyDecision d = policy.checkPayment(value, acc.get().balance());
        if (!d.allowed()) return "Payment not started: " + d.reason();
        PaymentService.PaymentSession s = payments.start(turn.accountId(), value);
        turn.paymentStarted(s.id(), value);
        return "Secure payment " + s.id() + " started for £" + value
            + ". Tell the customer to enter their card details on the secure keypad or payment page. Do not ask for card numbers.";
    }

    @Tool(description = "Report a water leak, burst pipe, low pressure or no water.")
    public String reportLeak(
        @ToolParam(description = "Where the problem is, for example 'outside my house' or a street name") String location,
        @ToolParam(description = "What the customer described") String description,
        @ToolParam(description = "True if the customer has no water at all") boolean noWaterAtAll,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "reportLeak");
        String priority = noWaterAtAll ? "URGENT" : "STANDARD";
        TicketStore.Ticket t = tickets.open(TicketStore.Kind.LEAK, turn.accountId(), priority + ": " + location + " - " + description);
        turn.ticketOpened(t.id());
        return "Leak report " + t.id() + " logged as " + priority + ". "
            + (noWaterAtAll ? "An engineer will be in touch within 4 hours." : "A team will inspect within 2 working days.");
    }

    @Tool(description = "Set up a monthly payment plan for a customer who is struggling to pay.")
    public String setUpPaymentPlan(
        @ToolParam(description = "Number of months to spread the cost over, between 2 and 12") int months,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "setUpPaymentPlan");
        Optional<Account> acc = verifiedAccount(turn);
        if (acc.isEmpty()) return notVerified();
        int m = Math.max(2, Math.min(12, months));
        BigDecimal monthly = acc.get().balance().divide(BigDecimal.valueOf(m), 2, RoundingMode.UP);
        accounts.setOnPaymentPlan(turn.accountId());
        TicketStore.Ticket t = tickets.open(TicketStore.Kind.PAYMENT_PLAN, turn.accountId(), m + " months at £" + monthly);
        turn.ticketOpened(t.id());
        return "Payment plan " + t.id() + " set up: " + m + " monthly payments of £" + monthly
            + ". The customer can also ask about help schemes for people on low incomes.";
    }

    @Tool(description = "Log a formal complaint.")
    public String openComplaint(
        @ToolParam(description = "Summary of the complaint") String summary,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "openComplaint");
        TicketStore.Ticket t = tickets.open(TicketStore.Kind.COMPLAINT, turn.accountId(), summary);
        turn.ticketOpened(t.id());
        return "Complaint " + t.id() + " logged. The customer will get a written response within 10 working days.";
    }

    @Tool(description = "Pass the conversation to a human team member.")
    public String requestHuman(
        @ToolParam(description = "Why a human is needed") String reason,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "requestHuman");
        TicketStore.Ticket t = tickets.open(TicketStore.Kind.HUMAN_HANDOFF, turn.accountId(), reason);
        turn.ticketOpened(t.id());
        return "Handoff " + t.id() + " created. A team member will contact the customer today.";
    }

    // ---- helpers ----

    private static TurnState turn(ToolContext ctx, String toolName) {
        Object t = ctx == null ? null : ctx.getContext().get(TURN_KEY);
        if (!(t instanceof TurnState state)) {
            throw new IllegalStateException("Tool called without a verified turn context");
        }
        state.toolUsed(toolName);
        return state;
    }

    private Optional<Account> verifiedAccount(TurnState turn) {
        PolicyDecision d = policy.checkAccountAccess(turn.accountId(), turn.accountId());
        return d.allowed() ? accounts.find(turn.accountId()) : Optional.empty();
    }

    private static String notVerified() {
        return "The customer is not verified, so account details cannot be shared. Ask them to verify first.";
    }
}
