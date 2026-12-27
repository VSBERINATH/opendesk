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
        PaymentService.PaymentSession s = payments.start("1001", new BigDecimal("42.50"), false).session();
        PaymentService.PaymentSession done = payments.complete(s.id(), true).orElseThrow();
        assertEquals(PaymentService.Status.PAID, done.status());
        assertTrue(done.transactionRef().startsWith("TXN-"));
        assertEquals(0, store.find("1001").orElseThrow().balance().signum());
    }

    @Test
    void secondPaymentRequestReusesThePendingOne() {
        PaymentService payments = new PaymentService(new AccountStore());
        PaymentService.StartResult first = payments.start("1003", new BigDecimal("50.00"), false);
        PaymentService.StartResult second = payments.start("1003", new BigDecimal("50.00"), false);
        assertEquals(PaymentService.StartOutcome.STARTED, first.outcome());
        assertEquals(PaymentService.StartOutcome.REUSED_PENDING, second.outcome());
        assertEquals(first.session().id(), second.session().id());
    }

    @Test
    void payingAgainTheSameDayNeedsConfirmation() {
        PaymentService payments = new PaymentService(new AccountStore());
        PaymentService.PaymentSession s = payments.start("1003", new BigDecimal("50.00"), false).session();
        payments.complete(s.id(), true);
        assertEquals(PaymentService.StartOutcome.POSSIBLE_DUPLICATE,
            payments.start("1003", new BigDecimal("50.00"), false).outcome());
        assertEquals(PaymentService.StartOutcome.STARTED,
            payments.start("1003", new BigDecimal("50.00"), true).outcome());
    }

    @Test
    void repeatedProviderCallbackNeverChargesTwice() {
        AccountStore store = new AccountStore();
        PaymentService payments = new PaymentService(store);
        PaymentService.PaymentSession s = payments.start("1003", new BigDecimal("100.00"), false).session();
        payments.complete(s.id(), true);
        payments.complete(s.id(), true);
        assertEquals(new BigDecimal("210.00"), store.find("1003").orElseThrow().balance());
    }

    @Test
    void verificationNeedsAccountAndPostcode() {
        CustomerVerifier v = new CustomerVerifier(new AccountStore());
        assertEquals(CustomerVerifier.Result.VERIFIED, v.verify("s1", "1001", "tq1 1aa"));
        assertEquals(CustomerVerifier.Result.WRONG_DETAILS, v.verify("s2", "1001", "TQ2 2BB"));
    }

    @Test
    void threeWrongAttemptsLockTheConversation() {
        CustomerVerifier v = new CustomerVerifier(new AccountStore());
        v.verify("s3", "1002", "X");
        v.verify("s3", "1002", "Y");
        assertEquals(CustomerVerifier.Result.LOCKED, v.verify("s3", "1002", "Z"));
        assertEquals(CustomerVerifier.Result.LOCKED, v.verify("s3", "1002", "TQ2 2BB"));
    }

    @Test
    void fraudIsDetectedAndHandedToAHuman() {
        TurnAnalyzer.Analysis a = analyzer.analyze("I didn't make this payment, it's fraud", Set.of(), 0);
        assertTrue(a.intents().contains(IntentType.FRAUD));
        assertTrue(a.handoff());
    }

    @Test
    void paymentNotShowingIsUnderstood() {
        assertTrue(splitter.split("I paid already but it's not showing").contains(IntentType.PAYMENT_STATUS));
    }

    @Test
    void twilioSignatureDetectsTampering() {
        java.util.Map<String, String> params = new java.util.HashMap<>();
        params.put("CallSid", "CA123");
        params.put("Result", "success");
        String sig = TwilioSignature.sign("secret", "https://example.com/voice/paid?session=PAY-1", params);
        assertTrue(TwilioSignature.isValid("secret", "https://example.com/voice/paid?session=PAY-1", params, sig));
        params.put("Result", "failed");
        assertFalse(TwilioSignature.isValid("secret", "https://example.com/voice/paid?session=PAY-1", params, sig));
        assertFalse(TwilioSignature.isValid("", "https://example.com", params, sig));
    }

    @Test
    void auditNotesAreStoredPerConversation() {
        AuditLog log = new AuditLog(null);
        log.record(new AuditLog.Entry(java.time.Instant.now(), "s1", "voice", "1001", "hi", "hello", List.of("OTHER"),
            "calm", false, List.of(), List.of(), null));
        assertEquals(1, log.forSession("s1").size());
        assertEquals(0, log.forSession("s2").size());
    }
}
