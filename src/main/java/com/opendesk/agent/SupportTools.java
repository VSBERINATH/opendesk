package com.opendesk.agent;

import com.opendesk.core.Account;
import com.opendesk.core.AccountStore;
import com.opendesk.core.CustomerVerifier;
import com.opendesk.core.PaymentService;
import com.opendesk.core.PolicyDecision;
import com.opendesk.core.PolicyGuard;
import com.opendesk.core.TicketStore;
import com.opendesk.core.TurnState;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * The actions the AI agent may take for the customer.
 *
 * Security design:
 *  - Account tools never take an account number from the model. The account comes from
 *    the verified session (ToolContext), so "show me account 1002" cannot reach another customer.
 *  - The only way to become verified is verifyCaller: account number AND postcode must match,
 *    with 3 attempts before the conversation is locked.
 *  - Money tools refuse to run while fraud is suspected.
 */
@Component
public class SupportTools {

    public static final String TURN_KEY = "turn";

    private final AccountStore accounts;
    private final TicketStore tickets;
    private final PaymentService payments;
    private final PolicyGuard policy;
    private final CustomerVerifier verifier;

    public SupportTools(AccountStore accounts, TicketStore tickets, PaymentService payments,
                        PolicyGuard policy, CustomerVerifier verifier) {
        this.accounts = accounts;
        this.tickets = tickets;
        this.payments = payments;
        this.policy = policy;
        this.verifier = verifier;
    }

    @Tool(description = "Verify who the customer is. Needs BOTH their account number and their postcode. Call this before anything about their account if they are not verified.")
    public String verifyCaller(
        @ToolParam(description = "The account number the customer gave, for example 1001") String accountNumber,
        @ToolParam(description = "The postcode the customer gave, for example TQ1 1AA") String postcode,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "verifyCaller");
        if (turn.isVerified()) return "The customer is already verified.";
        return switch (verifier.verify(turn.sessionId(), accountNumber, postcode)) {
            case VERIFIED -> {
                turn.markVerified(accountNumber.trim());
                yield "Verified. You can now help with this customer's account.";
            }
            case WRONG_DETAILS -> "Those details don't match our records. Do not say which part was wrong. Attempts left: "
                + verifier.attemptsLeft(turn.sessionId()) + ".";
            case LOCKED -> {
                TicketStore.Ticket t = tickets.open(TicketStore.Kind.HUMAN_HANDOFF, null,
                    "Verification locked after " + CustomerVerifier.MAX_ATTEMPTS + " failed attempts");
                turn.ticketOpened(t.id());
                yield "Too many wrong attempts. Verification is locked. Do not try again and do not give any account details. Handoff "
                    + t.id() + " created: a team member will help the customer.";
            }
        };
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

    @Tool(description = "Check the verified customer's recent card payments: status, amount, time and transaction number. Use when they say they paid but it is not showing.")
    public String checkPaymentStatus(ToolContext ctx) {
        TurnState turn = turn(ctx, "checkPaymentStatus");
        if (verifiedAccount(turn).isEmpty()) return notVerified();
        List<PaymentService.PaymentSession> list = payments.history(turn.accountId());
        if (list.isEmpty()) {
            return "No card payments found on this account in our system. If the customer was charged, open a billing dispute so the team can trace it with the bank.";
        }
        StringBuilder sb = new StringBuilder("Recent payments: ");
        for (PaymentService.PaymentSession p : list.subList(0, Math.min(5, list.size()))) {
            sb.append(p.id()).append(" £").append(p.amount()).append(" ").append(p.status());
            if (p.transactionRef() != null) sb.append(" (transaction ").append(p.transactionRef()).append(")");
            sb.append(" started ").append(p.createdAt()).append("; ");
        }
        sb.append("WAITING_FOR_CUSTOMER means the card was never entered, so no money was taken.");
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
        if (turn.moneyActionsBlocked()) {
            return "Dispute " + t.id() + " opened. No refund can be made while possible fraud is being checked by the security team.";
        }
        Optional<Account.Charge> dup = accounts.findDuplicateCharge(turn.accountId());
        if (dup.isEmpty()) {
            return "Dispute " + t.id() + " opened. No duplicate charge was found in our records, so no refund is made now; the billing team will review it within 5 working days.";
        }
        BigDecimal amount = dup.get().amount();
        PolicyDecision d = policy.checkRefund(amount);
        if (d.outcome() == PolicyDecision.Outcome.NEEDS_HUMAN) {
            TicketStore.Ticket r = tickets.open(TicketStore.Kind.REFUND_APPROVAL, turn.accountId(), "Refund £" + amount + " for duplicate charge " + dup.get().id());
            turn.ticketOpened(r.id());
            return "Dispute " + t.id() + " opened. Duplicate charge of £" + amount + " confirmed. " + d.reason() + " Approval request " + r.id() + " sent to the team.";
        }
        if (!d.allowed()) {
            return "Dispute " + t.id() + " opened. " + d.reason();
        }
        if (!accounts.markRefunded(dup.get().id())) {
            return "Dispute " + t.id() + " opened. Charge " + dup.get().id() + " was already refunded, so no second refund is made.";
        }
        // rule (see AccountStore.creditDuplicate): credit the bill first, refund to card only what was already paid
        BigDecimal toCard = accounts.creditDuplicate(turn.accountId(), amount);
        int cancelled = payments.cancelWaiting(turn.accountId());
        if (cancelled > 0) turn.paymentCancelled();
        BigDecimal newBalance = accounts.find(turn.accountId()).map(Account::balance).orElse(BigDecimal.ZERO);
        String money = toCard.signum() == 0
            ? "taken off the bill as a credit. The amount owed is now £" + newBalance + "."
            : "credited: £" + amount.subtract(toCard) + " off the bill and £" + toCard
                + " refunded to the original payment method only (3 to 5 working days). The amount owed is now £" + newBalance + ".";
        return "Dispute " + t.id() + " opened. Duplicate charge " + dup.get().id() + " of £" + amount + " confirmed and " + money
            + (cancelled > 0 ? " An earlier unfinished payment was cancelled because the amount changed." : "");
    }

    @Tool(description = "Start a secure card payment. The customer types the card on their keypad or the payment page. Never ask the customer to say or type card numbers in the conversation.")
    public String startSecurePayment(
        @ToolParam(description = "Amount in pounds to pay. Use 0 to pay the full amount owed.") double amount,
        @ToolParam(description = "Set true ONLY if the customer was told about a payment made today and clearly said they still want to pay again. Otherwise false.") boolean customerConfirmedPayingAgain,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "startSecurePayment");
        Optional<Account> acc = verifiedAccount(turn);
        if (acc.isEmpty()) return notVerified();
        if (turn.moneyActionsBlocked()) return "Payment not started: possible fraud is being checked. A team member will help.";
        BigDecimal value = amount <= 0 ? acc.get().balance() : BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
        PolicyDecision d = policy.checkPayment(value, acc.get().balance());
        if (!d.allowed()) return "Payment not started: " + d.reason();

        PaymentService.StartResult r = payments.start(turn.accountId(), value, customerConfirmedPayingAgain);
        PaymentService.PaymentSession s = r.session();
        return switch (r.outcome()) {
            case STARTED -> {
                turn.paymentStarted(s.id(), value);
                yield "Secure payment " + s.id() + " started for £" + value
                    + ". Tell the customer to enter their card details on the secure keypad or payment page. Do not ask for card numbers.";
            }
            case REUSED_PENDING -> {
                turn.paymentStarted(s.id(), s.amount());
                yield "A payment " + s.id() + " for £" + s.amount() + " is already waiting. No new payment was created, so the customer cannot be charged twice. Ask them to finish that one.";
            }
            case POSSIBLE_DUPLICATE -> "NOT started: this account already paid £" + s.amount() + " at " + s.completedAt()
                + " (transaction " + s.transactionRef() + "). Tell the customer and ask if they really want to pay again.";
        };
    }

    @Tool(description = "Report a water leak, burst pipe, low pressure or no water.")
    public String reportLeak(
        @ToolParam(description = "Where the problem is, for example 'outside my house' or a street name") String location,
        @ToolParam(description = "What the customer described") String description,
        @ToolParam(description = "True if the customer has no water at all") boolean noWaterAtAll,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "reportLeak");
        String priority = noWaterAtAll ? "URGENT" : "STANDARD";
        // anyone may report a leak in the street, so no verification is needed here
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
        // consent: a plan changes how the customer pays, so it is never set up unless they asked for one
        // (or said they are struggling and were offered one). Wanting to pay is NOT asking for a plan.
        if (!turn.paymentPlanAllowed()) {
            return "Payment plan NOT set up: the customer did not ask for one. If they want to pay, use startSecurePayment. "
                + "Only offer a plan if they say they are struggling, and set it up only after they agree.";
        }
        if (acc.get().balance().signum() <= 0) return "Nothing is owed on this account, so no payment plan is needed.";
        if (acc.get().onPaymentPlan()) return "This account is already on a payment plan. A team member can change it if needed.";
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
        // one complaint per conversation: repeating it does not open more tickets
        TicketStore.Ticket t = tickets.openOnce("CMP:" + turn.sessionId(), TicketStore.Kind.COMPLAINT, turn.accountId(), summary);
        turn.ticketOpened(t.id());
        return "Complaint " + t.id() + " logged. The customer will get a written response within 10 working days.";
    }

    @Tool(description = "Pass the conversation to a human team member.")
    public String requestHuman(
        @ToolParam(description = "Why a human is needed") String reason,
        ToolContext ctx) {
        TurnState turn = turn(ctx, "requestHuman");
        TicketStore.Ticket t = tickets.openOnce(handoffKey(turn.sessionId()), TicketStore.Kind.HUMAN_HANDOFF, turn.accountId(), reason);
        turn.ticketOpened(t.id());
        return "Handoff " + t.id() + " created. A team member will contact the customer today.";
    }

    // ---- helpers ----

    private static TurnState turn(ToolContext ctx, String toolName) {
        Object t = ctx == null ? null : ctx.getContext().get(TURN_KEY);
        if (!(t instanceof TurnState state)) {
            throw new IllegalStateException("Tool called without a turn context");
        }
        state.toolUsed(toolName);
        return state;
    }

    /** One handoff ticket per conversation, shared with the handoff AgentService opens by itself. */
    static String handoffKey(String sessionId) {
        return "HUM:" + sessionId;
    }

    /**
     * The only account a tool can ever see: the one verified in this conversation.
     * There is no account parameter for the model to fill in, so there is nothing to compare.
     */
    private Optional<Account> verifiedAccount(TurnState turn) {
        return turn.isVerified() ? accounts.find(turn.accountId()) : Optional.empty();
    }

    private static String notVerified() {
        return "The customer is NOT verified. Do not share any account details. Ask for their account number and postcode, then call verifyCaller.";
    }
}
