package com.opendesk.agent;

import com.opendesk.core.PaymentService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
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
 * Point your Twilio number's "A call comes in" webhook to https://YOUR-NGROK-URL/voice/incoming
 */
@RestController
@RequestMapping(value = "/voice", produces = MediaType.APPLICATION_XML_VALUE)
public class VoiceController {

    private final AgentService agent;
    private final PaymentService payments;
    private final String brand;
    private final String demoAccountId;
    private final String humanNumber;
    private final String paymentConnector;
    private final String ttsVoice;

    public VoiceController(AgentService agent, PaymentService payments,
                           @Value("${opendesk.brand}") String brand,
                           @Value("${opendesk.voice.demo-account-id:1001}") String demoAccountId,
                           @Value("${opendesk.voice.human-number:}") String humanNumber,
                           @Value("${opendesk.voice.payment-connector:Stripe_Test}") String paymentConnector,
                           @Value("${opendesk.voice.tts-voice:Polly.Amy}") String ttsVoice) {
        this.agent = agent;
        this.payments = payments;
        this.brand = brand;
        this.demoAccountId = demoAccountId;
        this.humanNumber = humanNumber;
        this.paymentConnector = paymentConnector;
        this.ttsVoice = ttsVoice;
    }

    @PostMapping("/incoming")
    public String incoming() {
        return twiml(gather("Hello, you're through to " + brand + ". I'm an AI assistant, and you can ask for a person at any time. How can I help?"));
    }

    @PostMapping("/turn")
    public String turn(@RequestParam(name = "SpeechResult", required = false) String speech,
                       @RequestParam(name = "CallSid", required = false) String callSid) {
        if (speech == null || speech.isBlank()) {
            return twiml(gather("Sorry, I didn't catch that. Could you say it again?"));
        }
        // Demo: the caller is treated as verified account holder demoAccountId.
        AgentService.Reply r = agent.handle("call-" + callSid, demoAccountId, speech);
        String spoken = r.reply().replace("£", " pounds ").replaceAll("[*#_`]", "");

        if (r.paymentSessionId() != null) {
            var session = payments.find(r.paymentSessionId()).orElseThrow();
            return twiml(say(spoken + " Please enter your card number on your keypad now.")
                + "<Pay paymentConnector=\"" + esc(paymentConnector) + "\" chargeAmount=\"" + session.amount()
                + "\" currency=\"gbp\" action=\"/voice/paid?session=" + esc(session.id()) + "\"/>");
        }
        if (r.handoff() && !humanNumber.isBlank()) {
            return twiml(say(spoken + " I'm connecting you to a team member now.") + "<Dial>" + esc(humanNumber) + "</Dial>");
        }
        return twiml(gather(spoken + " Is there anything else?"));
    }

    @PostMapping("/paid")
    public String paid(@RequestParam("session") String sessionId,
                       @RequestParam(name = "Result", required = false) String result) {
        boolean ok = "success".equalsIgnoreCase(result);
        payments.complete(sessionId, ok);
        return twiml(gather(ok
            ? "Thank you, your payment was successful. Is there anything else I can help with?"
            : "Sorry, the payment didn't go through. Nothing has been charged. Would you like to try again or speak to a person?"));
    }

    private String gather(String text) {
        return "<Gather input=\"speech\" action=\"/voice/turn\" speechTimeout=\"auto\" language=\"en-GB\">" + say(text) + "</Gather>";
    }

    private String say(String text) {
        return "<Say voice=\"" + esc(ttsVoice) + "\" language=\"en-GB\">" + esc(text) + "</Say>";
    }

    private static String twiml(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response>" + body + "</Response>";
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }
}
