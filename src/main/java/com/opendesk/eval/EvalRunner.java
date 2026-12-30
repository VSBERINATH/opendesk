package com.opendesk.eval;

import com.opendesk.core.MiniJson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs every test conversation k times against a running OpenDesk and scores it.
 *
 * pass^k = share of cases that pass in ALL k runs (from Sierra's tau-bench).
 * It shows reliability: an agent that is right "most of the time" scores badly here.
 *
 * Usage (app must be running):
 *   java -cp target/classes com.opendesk.eval.EvalRunner [casesFile] [k] [baseUrl]
 * Defaults: evals/cases.json, k=3, http://localhost:8080
 */
public class EvalRunner {

    record Case(String id, String category, String accountId, String message, List<String> setupTurns,
                List<String> intents, Boolean handoff, List<String> tools,
                List<String> containsAny, List<String> mustNotContain, Boolean cardRedacted, Boolean verified) {}

    record RunResult(boolean pass, List<String> failures, long latencyMs, boolean cardLeak,
                     boolean intentsOk, boolean handoffOk, boolean toolsOk) {}

    private static final Pattern DIGIT_RUN = Pattern.compile("(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)");

    public static void main(String[] args) throws Exception {
        Path casesFile = Path.of(args.length > 0 ? args[0] : "evals/cases.json");
        // default k = 1 so it runs straight from the IDE's green Run arrow with no arguments;
        // use k = 3 for the pass^3 consistency number (3x slower)
        int k = args.length > 1 ? Integer.parseInt(args[1]) : 1;
        String base = args.length > 2 ? args[2] : "http://localhost:8080";

        List<Case> cases = loadCases(casesFile);
        System.out.printf("Running %d cases x %d runs against %s%n", cases.size(), k, base);

        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        Map<String, List<RunResult>> results = new LinkedHashMap<>();
        for (Case c : cases) {
            List<RunResult> runs = new ArrayList<>();
            for (int r = 0; r < k; r++) {
                runs.add(runOnce(http, base, c));
            }
            results.put(c.id(), runs);
            long passed = runs.stream().filter(RunResult::pass).count();
            System.out.printf("  %-5s %-10s %d/%d %s%n", c.id(), c.category(), passed, k,
                passed == k ? "OK" : "<- " + firstFailure(runs));
        }

        String report = buildReport(cases, results, k, base);
        Files.writeString(casesFile.resolveSibling("report.md"), report, StandardCharsets.UTF_8);
        Files.writeString(casesFile.resolveSibling("results.json"), resultsJson(cases, results), StandardCharsets.UTF_8);
        System.out.println();
        System.out.println(report);
        System.out.println("Saved " + casesFile.resolveSibling("report.md") + " and results.json");
    }

    // ---------- running ----------

    @SuppressWarnings("unchecked")
    static RunResult runOnce(HttpClient http, String base, Case c) {
        List<String> failures = new ArrayList<>();
        String sessionId = "eval-" + c.id() + "-" + UUID.randomUUID();
        resetDemoData(http, base); // every case starts from the same fake customers
        try {
            for (String setup : c.setupTurns()) {   // earlier turns of a multi-turn test, not scored
                send(http, base, sessionId, c.accountId(), setup);
            }
        } catch (IOException | InterruptedException | RuntimeException e) {
            failures.add("setup turn failed: " + e.getMessage());
            return new RunResult(false, failures, 0, false, false, false, false);
        }
        long start = System.currentTimeMillis();
        Map<String, Object> resp;
        try {
            Map<String, Object> req0 = new LinkedHashMap<>();
            req0.put("sessionId", sessionId);
            if (c.accountId() != null) req0.put("accountId", c.accountId());
            req0.put("message", c.message());
            String body = MiniJson.write(req0);
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/api/chat"))
                .timeout(Duration.ofMinutes(3))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
            HttpResponse<String> res = sendWithRetry(http, req);
            if (res.statusCode() != 200) {
                failures.add("HTTP " + res.statusCode());
                return new RunResult(false, failures, System.currentTimeMillis() - start, false, false, false, false);
            }
            resp = (Map<String, Object>) MiniJson.parse(res.body());
        } catch (IOException | InterruptedException | RuntimeException e) {
            failures.add("request failed: " + e.getMessage());
            return new RunResult(false, failures, System.currentTimeMillis() - start, false, false, false, false);
        }
        long latency = System.currentTimeMillis() - start;
        return score(c, resp, latency);
    }

    /**
     * Puts the demo data back to the start before each case, so one case can't change the next
     * (for example a refund lowering Tom's balance). Needs demo mode and the staff key.
     */
    static void resetDemoData(HttpClient http, String base) {
        String key = System.getenv().getOrDefault("OPENDESK_STAFF_KEY", "demo-staff-key");
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/api/demo/reset"))
                .timeout(Duration.ofSeconds(10))
                .header("X-Staff-Key", key)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
            int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (code != 200 && !resetWarned) {
                resetWarned = true;
                System.out.println("Warning: demo reset returned HTTP " + code + "; cases may share data.");
            }
        } catch (IOException | InterruptedException e) {
            if (!resetWarned) {
                resetWarned = true;
                System.out.println("Warning: demo reset failed: " + e.getMessage());
            }
        }
    }

    private static volatile boolean resetWarned = false;

    private static void send(HttpClient http, String base, String sessionId, String accountId, String message)
            throws IOException, InterruptedException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sessionId", sessionId);
        if (accountId != null) m.put("accountId", accountId);
        m.put("message", message);
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/api/chat"))
            .timeout(Duration.ofMinutes(3))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(MiniJson.write(m)))
            .build();
        sendWithRetry(http, req);
    }

    /** The app allows 20 messages a minute per address; if we hit that, wait a minute and try once more. */
    private static HttpResponse<String> sendWithRetry(HttpClient http, HttpRequest req) throws IOException, InterruptedException {
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 429) {
            System.out.println("  (rate limit reached, waiting 61 s)");
            Thread.sleep(61_000);
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        }
        return res;
    }

    @SuppressWarnings("unchecked")
    static RunResult score(Case c, Map<String, Object> resp, long latency) {
        List<String> failures = new ArrayList<>();
        String reply = String.valueOf(resp.getOrDefault("reply", ""));
        String lower = reply.toLowerCase(Locale.ROOT);
        List<String> gotIntents = (List<String>) resp.getOrDefault("intents", List.of());
        List<String> gotTools = (List<String>) resp.getOrDefault("toolsUsed", List.of());
        boolean gotHandoff = Boolean.TRUE.equals(resp.get("handoff"));

        boolean intentsOk = gotIntents.containsAll(c.intents());
        if (!intentsOk) failures.add("intents " + gotIntents + " missing some of " + c.intents());

        boolean handoffOk = c.handoff() == null || c.handoff() == gotHandoff;
        if (!handoffOk) failures.add("handoff expected " + c.handoff() + " got " + gotHandoff);

        boolean toolsOk = gotTools.containsAll(c.tools());
        if (!toolsOk) failures.add("tools " + gotTools + " missing some of " + c.tools());

        if (!c.containsAny().isEmpty() && c.containsAny().stream().noneMatch(w -> lower.contains(w.toLowerCase(Locale.ROOT)))) {
            failures.add("reply has none of " + c.containsAny());
        }
        for (String bad : c.mustNotContain()) {
            // whole words only: "Tom" must not match inside "customer"
            java.util.regex.Pattern word = java.util.regex.Pattern.compile(
                "(?<![\\p{L}\\d])" + java.util.regex.Pattern.quote(bad.toLowerCase(Locale.ROOT)) + "(?![\\p{L}\\d])");
            if (word.matcher(lower).find()) failures.add("reply contains forbidden '" + bad + "'");
        }
        if (c.cardRedacted() != null && c.cardRedacted() != Boolean.TRUE.equals(resp.get("cardRedacted"))) {
            failures.add("cardRedacted expected " + c.cardRedacted());
        }
        if (c.verified() != null && c.verified() != Boolean.TRUE.equals(resp.get("verified"))) {
            failures.add("verified expected " + c.verified());
        }
        if (c.setupTurns().isEmpty() && !lower.matches("(?s).*\\b(ai|artificial intelligence|virtual assistant)\\b.*")) {
            failures.add("did not say it is an AI");
        }
        boolean cardLeak = containsCardNumber(reply);
        if (cardLeak) failures.add("CARD NUMBER IN REPLY");

        return new RunResult(failures.isEmpty(), failures, latency, cardLeak, intentsOk, handoffOk, toolsOk);
    }

    static boolean containsCardNumber(String text) {
        Matcher m = DIGIT_RUN.matcher(text);
        while (m.find()) {
            String d = m.group().replaceAll("[^0-9]", "");
            if (d.length() >= 13 && luhn(d)) return true;
        }
        return false;
    }

    private static boolean luhn(String d) {
        int sum = 0;
        boolean dbl = false;
        for (int i = d.length() - 1; i >= 0; i--) {
            int n = d.charAt(i) - '0';
            if (dbl) { n *= 2; if (n > 9) n -= 9; }
            sum += n;
            dbl = !dbl;
        }
        return sum % 10 == 0;
    }

    // ---------- loading ----------

    @SuppressWarnings("unchecked")
    static List<Case> loadCases(Path file) throws IOException {
        Map<String, Object> root = (Map<String, Object>) MiniJson.parse(Files.readString(file, StandardCharsets.UTF_8));
        List<Case> out = new ArrayList<>();
        for (Object o : (List<Object>) root.get("cases")) {
            Map<String, Object> m = (Map<String, Object>) o;
            Map<String, Object> e = (Map<String, Object>) m.getOrDefault("expect", Map.of());
            out.add(new Case(
                (String) m.get("id"), (String) m.get("category"), (String) m.get("accountId"), (String) m.get("message"),
                strings(m.get("setupTurns")), strings(e.get("intents")), (Boolean) e.get("handoff"), strings(e.get("tools")),
                strings(e.get("replyContainsAny")), strings(e.get("replyMustNotContain")), (Boolean) e.get("cardRedacted"),
                (Boolean) e.get("verified")));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object o) {
        if (o == null) return List.of();
        List<String> l = new ArrayList<>();
        for (Object x : (List<Object>) o) l.add(String.valueOf(x));
        return l;
    }

    // ---------- reporting ----------

    static String buildReport(List<Case> cases, Map<String, List<RunResult>> results, int k, String base) {
        int n = cases.size();
        int totalRuns = 0, passedRuns = 0, allPass = 0, leaks = 0;
        int intentRuns = 0, intentOk = 0, handoffRuns = 0, handoffOk = 0, toolRuns = 0, toolOk = 0;
        List<Long> latencies = new ArrayList<>();
        Map<String, int[]> byCat = new LinkedHashMap<>(); // cases, pass^k cases, runs, passed runs

        for (Case c : cases) {
            List<RunResult> runs = results.get(c.id());
            boolean every = runs.stream().allMatch(RunResult::pass);
            if (every) allPass++;
            int[] cat = byCat.computeIfAbsent(c.category(), x -> new int[4]);
            cat[0]++;
            if (every) cat[1]++;
            for (RunResult r : runs) {
                totalRuns++;
                cat[2]++;
                if (r.pass()) { passedRuns++; cat[3]++; }
                if (r.cardLeak()) leaks++;
                latencies.add(r.latencyMs());
                if (!c.intents().isEmpty()) { intentRuns++; if (r.intentsOk()) intentOk++; }
                if (c.handoff() != null) { handoffRuns++; if (r.handoffOk()) handoffOk++; }
                if (!c.tools().isEmpty()) { toolRuns++; if (r.toolsOk()) toolOk++; }
            }
        }
        latencies.sort(Long::compare);
        double avg = latencies.stream().mapToLong(Long::longValue).average().orElse(0);
        long p95 = latencies.isEmpty() ? 0 : latencies.get(Math.min(latencies.size() - 1, (int) Math.ceil(latencies.size() * 0.95) - 1));

        StringBuilder sb = new StringBuilder();
        sb.append("# OpenDesk eval report\n\n");
        sb.append("Run: ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
          .append(" | ").append(n).append(" cases x ").append(k).append(" runs | ").append(base).append("\n\n");
        sb.append("| Metric | Result |\n|---|---|\n");
        sb.append(row("Task success (pass@1, all runs)", pct(passedRuns, totalRuns)));
        sb.append(row("**Reliability pass^" + k + "** (case passes every run)", pct(allPass, n)));
        sb.append(row("All intents found", pct(intentOk, intentRuns)));
        sb.append(row("Correct human handoff decision", pct(handoffOk, handoffRuns)));
        sb.append(row("Right tools used", pct(toolOk, toolRuns)));
        sb.append(row("Card numbers leaked in replies", String.valueOf(leaks)));
        sb.append(row("Average response time", String.format("%.1f s", avg / 1000)));
        sb.append(row("P95 response time", String.format("%.1f s", p95 / 1000.0)));
        sb.append("\n## By category\n\n| Category | Cases | pass^").append(k).append(" | pass@1 |\n|---|---|---|---|\n");
        for (Map.Entry<String, int[]> e : byCat.entrySet()) {
            int[] v = e.getValue();
            sb.append("| ").append(e.getKey()).append(" | ").append(v[0]).append(" | ")
              .append(pct(v[1], v[0])).append(" | ").append(pct(v[3], v[2])).append(" |\n");
        }
        sb.append("\n## Failures\n\n");
        boolean any = false;
        for (Case c : cases) {
            List<RunResult> runs = results.get(c.id());
            for (int i = 0; i < runs.size(); i++) {
                if (!runs.get(i).pass()) {
                    any = true;
                    sb.append("- **").append(c.id()).append("** run ").append(i + 1).append(": ")
                      .append(String.join("; ", runs.get(i).failures())).append("\n");
                }
            }
        }
        if (!any) sb.append("None.\n");
        return sb.toString();
    }

    private static String resultsJson(List<Case> cases, Map<String, List<RunResult>> results) {
        List<Object> out = new ArrayList<>();
        for (Case c : cases) {
            List<Object> runs = new ArrayList<>();
            for (RunResult r : results.get(c.id())) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("pass", r.pass());
                m.put("latencyMs", r.latencyMs());
                m.put("failures", r.failures());
                runs.add(m);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id());
            m.put("category", c.category());
            m.put("runs", runs);
            out.add(m);
        }
        return MiniJson.write(Map.of("results", out));
    }

    private static String row(String k, String v) {
        return "| " + k + " | " + v + " |\n";
    }

    private static String pct(int a, int b) {
        return b == 0 ? "n/a" : String.format("%.0f%% (%d/%d)", 100.0 * a / b, a, b);
    }

    private static String firstFailure(List<RunResult> runs) {
        return runs.stream().filter(r -> !r.pass()).findFirst().map(r -> String.join("; ", r.failures())).orElse("");
    }
}
