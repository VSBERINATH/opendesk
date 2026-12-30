package com.opendesk.agent;

import com.opendesk.core.PaymentService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stands in for the payment provider's callback. In a real deployment the provider
 * (Stripe, Twilio Pay) collects the card and calls a signed webhook; OpenDesk only learns the result.
 * There is deliberately no endpoint here that accepts card details.
 */
@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService payments;
    private final boolean demoMode;

    public PaymentController(PaymentService payments, @Value("${opendesk.demo-mode:false}") boolean demoMode) {
        this.payments = payments;
        this.demoMode = demoMode;
    }

    @GetMapping("/{id}")
    public ResponseEntity<PaymentService.PaymentSession> get(@PathVariable String id) {
        return payments.find(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    /**
     * DEMO ONLY: simulates the provider saying the customer finished paying.
     * Switched off when opendesk.demo-mode=false, otherwise anyone could mark payments as paid.
     */
    @PostMapping("/{id}/simulate")
    public ResponseEntity<PaymentService.PaymentSession> simulate(@PathVariable String id,
                                                                  @RequestParam(defaultValue = "true") boolean success) {
        if (!demoMode) return ResponseEntity.notFound().build();
        return payments.complete(id, success).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
}
