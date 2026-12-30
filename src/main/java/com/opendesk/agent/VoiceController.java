package com.opendesk.agent;

import com.opendesk.core.PaymentService;
import com.opendesk.core.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import com.opendesk.core.TwilioSignature;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Phone calls through Twilio (no SDK needed: Twilio just wants TwiML XML back).
 *
 *   Caller speaks  -> Twilio speech-to-text -> /voice/turn -> AgentService -> reply
 *   Reply          -> Twilio text-to-speech -> caller hears it
 *   Payment        -> Twilio <Pay>: the caller types the card on the keypad,
 *                     the tones are hidden from us and the AI, Twilio returns only the result.
 *
 * Safety:
 *   - Every webhook must carry a valid X-Twilio-Signature (set opendesk.voice.twilio-auth-token),
 *     so nobody can fake "payment succeeded".
 *   - Callers are NOT trusted by phone number or name: the agent asks for account number + postcode.
 *   - The greeting says the call is with an AI and that notes are kept.
 *
 * Point your Twilio number's "A call comes in" webhook to {public-base-url}/voice/incoming
 */
@RestController
@RequestMapping(value = "/voice", produces = MediaType.APPLICATION_XML_VALUE)
public class VoiceController {

    private static final Logger log = LoggerFactory.getLogger(VoiceController.class);

    private final AgentService agent;
    private final PaymentService payments;
    private final String brand;
    private final String humanNumber;
    private final String paymentConnector;
    private final String ttsVoice;
    private final String authToken;
    private final String publicBaseUrl;
    private final boolean demoMode;
    private final RateLimiter callerLimiter = new RateLimiter(30, Duration.ofMinutes(1), Clock.systemUTC());

    public VoiceController(AgentService agent, PaymentService payments,
                           @Value("${opendesk.brand}") String brand,
                           @Value("${opendesk.voice.human-number:}") String humanNumber,
                           @Value("${opendesk.voice.payment-connector:Stripe_Test}") String paymentConnector,
                           @Value("${opendesk.voice.tts-voice:Polly.Amy}") String ttsVoice,
                           @Value("${opendesk.voice.twilio-auth-token:}") String authToken,
                           @Value("${opendesk.voice.public-base-url:}") String publicBaseUrl,
                           @Value("${opendesk.demo-mode:false}") boolean demoMode) {
        this.demoMode = demoMode;
        this.agent = agent;
        this.payments = payments;
        this.brand = brand;
        this.humanNumber = humanNumber;
        this.paymentConnector = paymentConnector;
        this.ttsVoice = ttsVoice;
        this.authToken = authToken;
        this.publicBaseUrl = publicBaseUrl.endsWith("/") ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
        if (authToken.isBlank()) {
            log.warn(demoMode
                ? "opendesk.voice.twilio-auth-token is empty: voice webhooks are open (demo mode only). /voice/paid stays closed."
                : "opendesk.voice.twilio-auth-token is empty: all voice webhooks are refused until it is set.");
        }
    }

    @PostMapping("/incoming")
    public ResponseEntity<String> incoming(@RequestParam Map<String, String> params,
                                           @RequestHeader(value = "X-Twilio-Signature", required = false) String sig) {
        if (!fromTwilio("/voice/incoming", params, sig)) return forbidden();
        return ok(gather("Hello, you're through to " + brand + ". I'm an AI assistant, and you can ask for a person at any time. "
            + "Notes of this call are kept for quality and safety. How can I help?"));
    }

    @PostMapping("/turn")
    public ResponseEntity<String> turn(@RequestParam Map<String, String> params,
                                       @RequestHeader(value = "X-Twilio-Signature", required = false) String sig) {
        if (!fromTwilio("/voice/turn", params, sig)) return forbidden();
        String speech = params.get("SpeechResult");
        String callSid = params.getOrDefault("CallSid", "unknown");
        if (!callerLimiter.allow(params.getOrDefault("From", callSid))) {
            return ok(say("Sorry, we're very busy. Please try again in a minute.") + "<Hangup/>");
        }
        if (speech == null || speech.isBlank()) {
            return ok(gather("Sorry, I didn't catch that. Could you say it again?"));
        }
        // Callers are not pre-verified: the agent will ask for account number + postcode.
        AgentService.Reply r = agent.handle("call-" + callSid, "voice", null, speech);
        String spoken = r.reply().replace("£", " pounds ").replaceAll("[*#_`]", "");

        if (r.paymentSessionId() != null) {
            var found = payments.find(r.paymentSessionId());
            if (found.isPresent() && found.get().status() == PaymentService.Status.WAITING_FOR_CUSTOMER) {
                var session = found.get();
                return ok(say(spoken + " Please enter your card number on your keypad now.")
                    + "<Pay paymentConnector=\"" + esc(paymentConnector) + "\" chargeAmount=\"" + session.amount()
                    + "\" currency=\"gbp\" action=\"/voice/paid?session=" + esc(session.id()) + "\"/>");
            }
        }
        if (r.handoff() && !humanNumber.isBlank()) {
            return ok(say(spoken + " I'm connecting you to a team member now.") + "<Dial>" + esc(humanNumber) + "</Dial>");
        }
        return ok(gather(spoken + " Is there anything else?"));
    }

    @PostMapping("/paid")
    public ResponseEntity<String> paid(@RequestParam Map<String, String> params,
                                       @RequestHeader(value = "X-Twilio-Signature", required = false) String sig) {
        String sessionId = params.get("session");
        // Twilio signs the action URL including ?session=..., and the POST body separately
        Map<String, String> body = new HashMap<>(params);
        body.remove("session");
        // Money changes here, so this endpoint is never open: it always needs a valid Twilio signature.
        if (authToken.isBlank() || !fromTwilio("/voice/paid?session=" + sessionId, body, sig)) return forbidden();

        boolean ok = "success".equalsIgnoreCase(params.get("Result"));
        var result = payments.complete(sessionId, ok); // idempotent: a repeated callback never charges twice
        if (result.isPresent() && result.get().status() == PaymentService.Status.PAID) {
            String ref = result.get().transactionRef();
            return ok(gather("Thank you, your payment was successful. Your transaction number is "
                + spellOut(ref) + ". Is there anything else I can help with?"));
        }
        return ok(gather("Sorry, the payment didn't go through. Nothing has been charged. "
            + "Would you like to try again or speak to a person?"));
    }

    // ---- helpers ----

    private boolean fromTwilio(String path, Map<String, String> params, String signature) {
        if (authToken.isBlank()) return demoMode; // fail closed: open only in demo mode, warned at start-up
        boolean valid = TwilioSignature.isValid(authToken, publicBaseUrl + path, params, signature);
        if (!valid) log.warn("Rejected voice webhook with a bad Twilio signature: {}", path);
        return valid;
    }

    private static ResponseEntity<String> forbidden() {
        return ResponseEntity.status(403).body(twiml("<Reject/>"));
    }

    private static ResponseEntity<String> ok(String body) {
        return ResponseEntity.ok(twiml(body));
    }

    private String gather(String text) {
        return "<Gather input=\"speech dtmf\" action=\"/voice/turn\" speechTimeout=\"auto\" language=\"en-GB\">" + say(text) + "</Gather>";
    }

    private String say(String text) {
        return "<Say voice=\"" + esc(ttsVoice) + "\" language=\"en-GB\">" + esc(text) + "</Say>";
    }

    private static String twiml(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>" + body + "</Response>";
    }

    /** "TXN-20261226-000123" read out clearly: "T X N 2 0 2 6 ..." */
    static String spellOut(String ref) {
        if (ref == null) return "";
        return String.join(" ", ref.replace("-", "").split(""));
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }
}
