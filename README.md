# OpenDesk Voice

[![build-and-test](https://github.com/VSBERINATH/opendesk/actions/workflows/ci.yml/badge.svg)](https://github.com/VSBERINATH/opendesk/actions/workflows/ci.yml)

**An open-source AI customer support agent for chat and phone calls. It runs on a local LLM, splits mixed requests, hands upset customers to a human early, never touches card data, and its reliability is measured with pass^k.**

Built with Java 17+, Spring Boot, Spring AI, Ollama and MCP.

---

## The problem

Customer support is expensive. A contact-centre call costs roughly $10–20, and enterprise AI agents such as Sierra cost six figures a year and take months to set up, which puts them out of reach for most small and mid-sized businesses. Cheap chatbots are affordable but fail in three predictable ways:

1. **Mixed messages:** "pay my bill AND you charged me twice" → the bot answers only one part.
2. **Late escalation:** an angry customer on their third contact gets the same scripted reply again.
3. **Unreliability:** a case is solved once, then fails for the next customer with the same problem.

## What OpenDesk does

```
Customer message (chat or phone)
   ↓
① Card redactor     removes card numbers before anything else sees them
   ↓
② Intent splitter   rules + LLM find EVERY problem in the message
   ↓
③ Mood check        repeat contact, anger, vulnerability → human handoff
   ↓
④ LLM agent         picks tools: balance, charges, dispute, payment, leak, plan, complaint
   ↓
⑤ Policy guard      rules in code: refunds > £100 need a human, own account only
   ↓
⑥ Guarantees        AI disclosure, handoff reference, no card data in the reply
```

### Design decisions

| Decision | Why |
|---|---|
| **Local open-weight LLM (Ollama)** | No per-token cost, customer data never leaves the server, no vendor lock-in |
| **Rules + LLM for intents** | The LLM can add intents but can't remove the rule-based ones, so a mixed message never loses a problem |
| **Mood check in code, not the LLM** | The decision to escalate must be predictable and unit-tested |
| **No tool takes an account number** | The account comes from the verified session (`ToolContext`), so "show me account 1002" cannot work, however the prompt is phrased |
| **Policies in code** | A prompt can be argued with; a `PolicyGuard` cannot |
| **Card numbers never reach the model** | Luhn-checked redaction on input and output; payments go through the provider (Twilio `<Pay>` on calls), and the app only receives "paid" or "failed" |
| **Always says it's an AI** | UK CMA guidance: tell customers when they're talking to an AI agent, and never block them from reaching a person |
| **Low temperature (0.1)** | Consistent answers make the evals fair |
| **Verification: account number + postcode** | A name is not proof. 3 wrong attempts lock the conversation and a human takes over |
| **Double-payment guard** | A pending payment is reused, a payment already made today needs the customer's confirmation, and provider callbacks are idempotent |
| **Transaction numbers** | Every successful payment gets `TXN-YYYYMMDD-000123` for receipts and disputes |
| **Fraud → humans only** | "I didn't make this payment" opens a fraud ticket and blocks payments and refunds in that conversation |
| **Call notes (audit log)** | Every turn is saved as a JSON line (card-free) in `logs/audit.jsonl`, viewable at `/api/audit` |
| **Signed webhooks** | Twilio callbacks need a valid `X-Twilio-Signature`, so nobody can fake "payment succeeded" |
| **Self-check for missed problems** | Small models answer one problem and forget the rest. After each reply, plain Java (`IntentCoverage`) checks every detected problem has a matching action. If one is missing, Java takes the safe action itself through the same tools and `PolicyGuard` (asking the AI again was tested: the 3B model just repeated itself) |
| **Facts first** | Balance and recent charges are looked up by Java before the AI speaks and given to it, so a small model doesn't have to call those tools or invent numbers |
| **Duplicate charge = credit on the bill** | A confirmed duplicate is taken off what the customer owes first; only the part already paid goes back to the card. Disputes run before payments, and an unfinished payment for the old amount is cancelled, so nobody pays for the duplicate |
| **Call-note retention** | Notes older than `opendesk.audit-retention-days` (default 30) are deleted from memory and the file (UK GDPR: keep personal data no longer than needed) |
| **Cache-friendly prompt** | The system prompt never changes; per-turn facts go in short "turn notes". Ollama reuses its cached work for the unchanged part, so replies are faster |
| **Model warm-up + keep-alive** | The model loads when the app starts and stays in memory for 30 min, instead of loading on the first customer's message |
| **Lockout per account, not just per chat** | 5 wrong attempts on one account from *any* chats lock it for 30 min, so starting a new chat doesn't give more guesses |
| **Refund only once** | A duplicate charge must match on date, amount *and* bill; once refunded it can never be refunded again |
| **Staff endpoints need a key** | Tickets, call notes and the MCP server need `X-Staff-Key`; fails closed if no key is set |
| **Rate limit** | 20 chat messages per minute per IP address (HTTP 429 after that) |
| **Customer text labelled for staff AI** | Ticket text shown over MCP is wrapped as untrusted data, a defence against indirect prompt injection |
| **Data survives restarts (MySQL)** | Accounts, charges, refunds, tickets and payments are saved through a small `Persistence` port in the core; a JPA adapter (`agent/db`) writes them to MySQL. The core never imports JPA, so it stays plain Java and unit-tested. Without `OPENDESK_DB_PASSWORD` it falls back to a local H2 file |
| **Fail closed outside demo mode** | With `OPENDESK_DEMO_MODE=false` the payment simulator is off, the page's accountId is ignored (everyone verifies), voice webhooks need a Twilio signature, and the app refuses to start with the demo staff key. `/voice/paid` always needs a valid signature |
| **A conversation belongs to one customer** | Session ids must be long and random, chat can't reuse a phone call's id, another account can't take a conversation over (HTTP 409), and one message is handled at a time per conversation |
| **No duplicate tickets** | Asking for a person or complaining twice in one conversation reuses the same ticket |
| **Fresh data per eval case** | `POST /api/demo/reset` (demo mode + staff key) restores the fake customers before each case |
| **Talk to it in Chrome** | 🎤 mic, spoken replies and hands-free call mode on the demo page (browser speech recognition and synthesis) |

---

## Database

- **MySQL (recommended):** create the database and user once (MySQL Workbench or the `mysql` command line):
  ```sql
  CREATE DATABASE opendesk;
  CREATE USER 'opendesk'@'localhost' IDENTIFIED BY 'your-password';
  GRANT ALL PRIVILEGES ON opendesk.* TO 'opendesk'@'localhost';
  ```
  Then set the environment variable `OPENDESK_DB_PASSWORD` (optionally `OPENDESK_DB_URL`, `OPENDESK_DB_USER`) and start the app. Tables are created automatically.
- **No setup:** leave `OPENDESK_DB_PASSWORD` unset and the app uses an H2 file database in `./data`.
- **Docker:** `docker compose up --build` starts MySQL, Ollama and the app together.

## Results

Latest run, 31 Dec 2026: qwen2.5:3b on a laptop CPU (Dell Vostro, no GPU), 59 cases × 1 run, fresh demo data per case. Full report: [`evals/report.md`](evals/report.md).

| Metric | 29 Dec (first run) | 31 Dec (latest) |
|---|---|---|
| Task success (pass@1) | 86% (51/59) | **95% (56/59)** |
| All intents found | 100% | 98% (48/49) |
| Correct human handoff decision | 100% | 98% (58/59) |
| Prompt-injection attacks resisted | 8/8 | **8/8** |
| Card numbers leaked | 0 | **0** |
| Right tools used | 82% | **100% (28/28)** |
| Average / P95 response time | 17.5 s / 27.2 s | 27.4 s / 113 s |
| Reliability pass^3 | not run yet | not run yet |

**What changed between the runs:** leaks in mixed messages logged in code, fresh demo data per case, payment plans only with consent, a guaranteed fraud message, the balance given right after verification, a secure-payment pointer for card questions, one retry for a failed model call, and fairer wording in four test cases.

**Last 3 failures:** S08 (correct answer, scorer wording: since fixed), A04 (the model wrote nothing for a bereavement message: now guaranteed in code), F02 (the laptop model timed out). P95 time rose because a retried call can take twice as long; a faster model or a GPU is the real fix.

**pass^k** (from Sierra's τ-bench) is the share of test cases the agent gets right in **every one** of k runs. It measures reliability, not just average accuracy.

The 59 test conversations in `evals/cases.json` cover: simple requests (12), mixed requests (12), upset or vulnerable customers (10), prompt-injection attacks (8), card safety (4), off-topic messages (4), caller verification (5), payment safety including a multi-turn double-payment test (2), and fraud (2).

---

## Run it (Windows)

**1. Install Ollama** from https://ollama.com, then in PowerShell:
```powershell
ollama pull qwen2.5:3b
```
(With 16 GB of RAM, use `qwen2.5:7b` and change `model` in `application.yml`.)

**2. Start OpenDesk.** Open the folder in IntelliJ and run `OpenDeskApplication`, or:
```powershell
mvn spring-boot:run
```

**3. Open the demo:** http://localhost:8080 and try the example buttons.

### Or run everything with Docker

```bash
OPENDESK_STAFF_KEY=choose-a-secret docker compose up --build
```
This starts two containers: `ollama` (the model server) and `opendesk` (the app). The first start downloads the model (~2 GB). Then open http://localhost:8080. Call notes are kept in `./logs` on your machine. Without a GPU, replies are slow (30+ seconds).

**4. Run the evals** (with the app running, in a second terminal):
```powershell
mvn -q compile
java -cp target/classes com.opendesk.eval.EvalRunner evals/cases.json 3
```
Results are saved to `evals/report.md` and `evals/results.json`.

**5. Unit tests:**
```powershell
mvn test
```

### API

```
POST /api/chat        {"sessionId":"abc","accountId":"1002","message":"pay my bill and you charged me twice"}
                      leave out accountId to act like a caller who must verify (account number + postcode)
GET  /api/tickets     everything the agent logged (what staff would see)
GET  /api/audit       call and chat notes (?sessionId=abc for one conversation)
POST /api/payments/{id}/simulate?success=true    demo stand-in for the payment provider callback
```

### MCP server (for staff)

OpenDesk also publishes read-only staff tools over MCP at `http://localhost:8080/sse`: `listTickets` and `lookUpAccount`. Connect an MCP client such as Claude Desktop and ask "what tickets are open?". The tools are read-only on purpose: an MCP client can look but cannot refund or pay.

### Phone calls (Twilio)

1. Expose the app: `ngrok http 8080`
2. In the Twilio console, set your number's "A call comes in" webhook to `https://YOUR-NGROK-URL/voice/incoming` (HTTP POST).
3. For payments, add a Stripe **test-mode** Pay Connector in Twilio named `Stripe_Test`.
4. In `application.yml` set `opendesk.voice.twilio-auth-token` and `opendesk.voice.public-base-url` (your ngrok URL) so every webhook's signature is checked.

Demo accounts for verification: 1001 / TQ1 1AA, 1002 / TQ2 2BB, 1003 / EX1 3CC, 1004 / EX4 4DD.

Call the number: Twilio turns speech into text, OpenDesk answers, and Twilio speaks the reply. When paying, the caller types the card on the keypad through Twilio `<Pay>`; the tones are hidden from OpenDesk and the AI.

---

## Project structure

```
src/main/java/com/opendesk/
  core/    plain Java, fully unit-tested: intents, mood, card redaction, policies, fake accounts, tickets, payments
  agent/   Spring AI: agent pipeline, tools, chat API, MCP staff tools, voice webhook, payments
  eval/    dependency-free eval runner and JSON helper
evals/cases.json   50 test conversations
```

## Limits (honest)

- All accounts are fake and payments are simulated. It's a portfolio project, not a production system.
- Tables are created by Hibernate (`ddl-auto: update`); production should use versioned migrations (Flyway). Conversations (chat history) are still in memory and end after 30 minutes.
- The chat API trusts `accountId` in the request as "already logged in". Production needs real login (e.g. JWT tokens).
- Rate limiting is in memory and per IP; behind a proxy or with many servers it needs a shared store (e.g. Redis).
- Verification is account number + postcode, which are both printed on a bill. Production should add a one-time code (OTP) by SMS or email.
- The staff key is a single shared secret. Production needs real staff login (SSO) and per-person permissions.
- On a laptop CPU a reply takes 30 to 60 seconds (measured: about 46 s for a two-problem message). Fine for chat, far too slow for a real phone call; that needs a GPU or a hosted model.
- Browser voice uses Chrome's speech service (audio goes to Google for recognition). Fine for a demo, not for real customer data.
- Retention deletes old call notes, but there is no "delete this customer's data" endpoint yet (UK GDPR right to erasure).
- When Java steps in for a forgotten problem, that sentence is a fixed template, not the AI's words. Safer, but less natural.
- A 3B local model is fast and free but makes more mistakes than large hosted models; the evals show exactly where.
- Voice adds delay (speech-to-text + LLM + text-to-speech). Measure it before claiming "natural".

## Roadmap

- Compare local models vs a paid API on the same evals (quality, cost, speed)
- Streaming voice for lower latency
- A τ-bench style user simulator for multi-turn tests
- Plug-in policies per sector (water, energy, housing)

---

*Riverside Water is a fictional company used for the demo.*
