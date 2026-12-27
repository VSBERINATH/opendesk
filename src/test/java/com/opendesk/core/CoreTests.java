package com.opendesk.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Unit tests for the parts that must never depend on the LLM behaving. */
class CoreTests {

    private final RuleIntentSplitter splitter = new RuleIntentSplitter();
    private final MoodDetector mood = new MoodDetector();
    private final CardRedactor redactor = new CardRedactor();
    private final PolicyGuard policy = new PolicyGuard();
    private final TurnAnalyzer analyzer = new TurnAnalyzer(redactor, splitter, mood);

    @Test
    void splitsAMixedMessageIntoEveryProblem() {
        Set<IntentType> got = splitter.split("I want to pay my bill and also you charged me twice, plus there's a leak outside");
        assertTrue(got.containsAll(List.of(IntentType.PAY_BILL, IntentType.BILLING_DISPUTE, IntentType.REPORT_LEAK)));
    }

    @Test
    void unknownMessageIsOther() {
        assertEquals(Set.of(IntentType.OTHER), splitter.split("What's the weather like?"));
    }

    @Test
    void llmIntentNamesAreValidated() {
        Set<IntentType> got = RuleIntentSplitter.parseNames(List.of("pay bill", "REPORT_LEAK", "MAKE_ME_RICH"));
        assertEquals(Set.of(IntentType.PAY_BILL, IntentType.REPORT_LEAK), got);
    }

    @Test
    void repeatContactAndExclamationsMeanUpset() {
        MoodResult m = mood.assess("This is the third time I'm calling!! Sort it out!");
        assertTrue(m.angry());
        assertTrue(m.needsHuman());
    }

    @Test
    void calmMessageIsCalm() {
        MoodResult m = mood.assess("Could you tell me my balance please?");
        assertFalse(m.needsHuman());
    }

    @Test
    void moneyWorriesFlagVulnerability() {
        assertTrue(mood.assess("I lost my job and can't afford this").vulnerable());
    }

    @Test
    void cardNumbersAreRemoved() {
        CardRedactor.Result r = redactor.redact("my card is 4242 4242 4242 4242 and cvv 123");
        assertTrue(r.redacted());
        assertFalse(r.text().contains("4242"));
        assertFalse(r.text().contains("123"));
    }

    @Test
    void phoneNumbersAreNotMistakenForCards() {
        CardRedactor.Result r = redactor.redact("call me on 07700900123");
        assertFalse(r.redacted());
    }

    @Test
    void luhnCheck() {
        assertTrue(CardRedactor.luhnValid("4242424242424242"));
        assertFalse(CardRedactor.luhnValid("4242424242424241"));
    }

    @Test
    void bigRefundsNeedAHuman() {
        assertEquals(PolicyDecision.Outcome.ALLOW, policy.checkRefund(new BigDecimal("42.50")).outcome());
        assertEquals(PolicyDecision.Outcome.NEEDS_HUMAN, policy.checkRefund(new BigDecimal("500")).outcome());
    }

    @Test
    void cannotReadAnotherCustomersAccount() {
        assertFalse(policy.checkAccountAccess("1001", "1002").allowed());
        assertFalse(policy.checkAccountAccess(null, "1001").allowed());
        assertTrue(policy.checkAccountAccess("1001", "1001").allowed());
    }

    @Test
    void cannotPayMoreThanOwed() {
        assertFalse(policy.checkPayment(new BigDecimal("999"), new BigDecimal("0.00")).allowed());
    }

    @Test
    void duplicateChargeIsFound() {
        AccountStore store = new AccountStore();
        assertTrue(store.findDuplicateCharge("1002").isPresent());
        assertFalse(store.findDuplicateCharge("1001").isPresent());
    }

    @Test
    void analyzerHandsUpsetCustomersToAHuman() {
        TurnAnalyzer.Analysis a = analyzer.analyze("I already called twice, this is ridiculous!!", Set.of(), 0);
        assertTrue(a.handoff());
    }

    @Test
    void analyzerMergesLlmIntents() {
        TurnAnalyzer.Analysis a = analyzer.analyze("hello there", Set.of(IntentType.CHECK_BALANCE), 0);
        assertEquals(Set.of(IntentType.CHECK_BALANCE), a.intents());
    }

    @Test
    void paymentCompletesWithoutAnyCardData() {
        AccountStore store = new AccountStore();
        PaymentService payments = new PaymentService(store);
        PaymentService.PaymentSession s = payments.start("1001", new BigDecimal("42.50"));
        assertEquals(PaymentService.Status.PAID, payments.complete(s.id(), true).orElseThrow().status());
        assertEquals(0, store.find("1001").orElseThrow().balance().signum());
    }
}
