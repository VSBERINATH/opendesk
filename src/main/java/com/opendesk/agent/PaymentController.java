package com.opendesk.agent;

import com.opendesk.core.PaymentService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stands in for the payment provider's callback. In a real deployment the provider
 * (Stripe, Twilio Pay) collects the card and calls this; OpenDesk only learns the result.
 * There is deliberately no endpoint here that accepts card details.
 */
@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping("/{id}")
    public ResponseEntity<PaymentService.PaymentSession> get(@PathVariable String id) {
        return payments.find(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    /** Demo only: simulates the provider reporting that the customer finished paying. */
    @PostMapping("/{id}/simulate")
    public ResponseEntity<PaymentService.PaymentSession> simulate(@PathVariable String id,
                                                                  @RequestParam(defaultValue = "true") boolean success) {
        return payments.complete(id, success).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
}
