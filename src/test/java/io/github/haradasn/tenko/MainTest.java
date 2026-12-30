package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** 手元に立てた偽の GitHub と ntfy を相手に、コマンドを端から端まで動かす。 */
class MainTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();
    private final Map<String, String> env = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
    private final List<String> tokens = new ArrayList<>();
    private final List<JsonNode> notices = new ArrayList<>();
    /** 動いた時刻。 */
    private final List<String> runs = new ArrayList<>();

    private HttpServer server;
    private String now = "2026-12-10T00:00:00Z";
    private String state = "active";
    private String yaml = "on: { schedule: [ { cron: '0 */6 * * *' } ] }";
    private int githubStatus = 200;
    private int ntfyStatus = 200;

    @TempDir
    Path directory;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/repos/me/app/", this::github);
        server.createContext("/", this::ntfy);
        server.start();
        env.put("TENKO_NTFY_URL", url() + "/secret-topic");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void github(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath().substring("/repos/me/app".length());
        Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
        requests.add(exchange.getRequestMethod() + " " + path);
        tokens.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
        if (githubStatus != 200) {
            exchange.getResponseHeaders().set("X-RateLimit-Remaining", githubStatus == 403 ? "0" : "10");
            reply(exchange, githubStatus, "{}");
            return;
        }
        reply(exchange, 200, switch (path) {
            case "/actions/workflows" -> """
                    {"workflows": [
                      {"name": "job", "path": ".github/workflows/job.yml", "state": "%s", "updated_at": "2026-12-09T09:00:00.000+09:00"},
                      {"name": "Dependabot", "path": "dynamic/dependabot/updates", "state": "active", "updated_at": "2026-12-01T00:00:00Z"}
                    ]}""".formatted(state);
            case "/contents/.github/workflows/job.yml" -> yaml;
            case "/commits" -> """
                    [{"sha": "abc", "commit": {"committer": {"date": "2026-01-01T00:00:00Z"}}}]""";
            case "/actions/workflows/job.yml/runs" -> runsPage(query);
            default -> throw new IllegalStateException(path);
        });
    }

    private String runsPage(Map<String, String> query) {
        assertEquals("schedule", query.get("event"));
        String[] range = query.get("created").split("\\.\\.");
        List<String> matched = runs.stream()
                .filter(run -> run.compareTo(range[0]) >= 0 && run.compareTo(range[1]) <= 0)
                .toList();
        int from = (Integer.parseInt(query.get("page")) - 1) * 100;
        // 本物の GitHub と同じく、1,000件より先は返さない
        List<String> page = matched.subList(Math.min(from, matched.size()), Math.min(Math.min(from + 100, 1000), matched.size()));
        return "{\"total_count\": %d, \"workflow_runs\": [%s]}".formatted(
                matched.size(),
                String.join(",", page.stream().map("{\"created_at\": \"%s\"}"::formatted).toList()));
    }

    private void ntfy(HttpExchange exchange) throws IOException {
        notices.add(JSON.readTree(exchange.getRequestBody()));
        reply(exchange, ntfyStatus, "{}");
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> query = new TreeMap<>();
        if (raw != null) {
            for (String pair : raw.split("&")) {
                String[] parts = pair.split("=", 2);
                query.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
        }
        return query;
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var stream = exchange.getResponseBody()) {
            stream.write(bytes);
        }
    }

    private int run(String... args) {
        out.getBuffer().setLength(0);
        err.getBuffer().setLength(0);
        CommandLine cli = Main.commandLine(
                new Main(env, Clock.fixed(Instant.parse(now), ZoneOffset.UTC), URI.create(url())));
        return cli.setOut(new PrintWriter(out, true)).setErr(new PrintWriter(err, true)).execute(args);
    }

    private int notifyRun() {
        return run("notify", "me/app", "--timezone=UTC", "--state=" + directory.resolve("deep/state.json"));
    }

    @Test
    void 表で出す() {
        runs.addAll(List.of("2026-12-09T00:02:00Z", "2026-12-09T14:00:00Z"));
        assertEquals(Main.OK, run("check", "me/app", "--days=1", "--timezone=Asia/Tokyo", "--list"));
        assertEquals("""
                me/app  12/9(水) 09:00 〜 12/10(木) 09:00 (Asia/Tokyo)
                  ワークフロー  予定  動いた  遅れ  抜け  待ち  遅れの中央値  最長の空き
                  job.yml          4       2     1     1     1           2分  13時間58分
                  抜け job.yml  12/9(水) 15:00
                """.replace("\n", System.lineSeparator()), out.toString());
        assertTrue(requests.stream().allMatch(request -> request.startsWith("GET ")), requests::toString);
    }

    @Test
    void 抜けがあれば_頼んだときだけ終了コードで伝える() {
        assertEquals(Main.OK, run("check", "me/app"));
        assertEquals(Main.PROBLEM, run("check", "me/app", "--fail-on-missed"));
    }

    @Test
    void JSONで出す() throws IOException {
        runs.addAll(List.of("2026-12-09T00:02:00Z", "2026-12-09T14:00:00Z"));
        assertEquals(Main.OK, run("check", "me/app", "--days=1", "--json"));
        JsonNode workflow = JSON.readTree(out.toString()).path(0).path("workflows").path(0);
        assertEquals(4, workflow.path("expected").asInt());
        assertEquals(2, workflow.path("ran").asInt());
        assertEquals(1, workflow.path("late").asInt());
        assertEquals("2026-12-09T06:00:00Z", workflow.path("missedAt").path(0).asText());
        assertEquals("0 */6 * * *", workflow.path("schedules").path(0).path("cron").asText());
    }

    @Test
    void 止められたワークフローは_止まった時刻までを数える() {
        state = "disabled_manually";
        assertEquals(Main.OK, run("check", "me/app", "--days=3", "--timezone=UTC", "--give-up=6h"));
        // 12/7 0:00 から、止まった 12/9 0:00 の前まで
        assertTrue(out.toString().contains("job.yml          8       0     0     8     0"), out::toString);
        assertTrue(out.toString().contains("12/9(水) 00:00 に止められています"), out::toString);
    }

    @Test
    void 千件を超える履歴も_期間を分けて全部読む() throws IOException {
        yaml = "on: { schedule: [ { cron: '*/5 * * * *' } ] }";
        Instant last = Instant.parse(now);
        for (Instant at = last.minusSeconds(8 * 86400L); at.isBefore(last); at = at.plusSeconds(300)) {
            runs.add(at.toString());
        }
        assertEquals(2304, runs.size());
        assertEquals(Main.OK, run("check", "me/app", "--days=6", "--json"));
        JsonNode workflow = JSON.readTree(out.toString()).path(0).path("workflows").path(0);
        assertEquals(1728, workflow.path("ran").asInt());
        assertEquals(0, workflow.path("missed").asInt());
    }

    @Test
    void トークンはあれば使い_なければ付けない() {
        run("check", "me/app");
        assertEquals("null", tokens.getFirst());
        tokens.clear();
        env.put("GH_TOKEN", "t0ken");
        run("check", "me/app");
        assertEquals("Bearer t0ken", tokens.getFirst());
        assertFalse(out.toString().contains("t0ken"));
    }

    @Test
    void 読めなければ理由を出して失敗で終わる() {
        githubStatus = 403;
        assertEquals(Main.FAILED, run("check", "me/app"));
        assertTrue(err.toString().contains("回数の上限"), err::toString);
        githubStatus = 404;
        assertEquals(Main.FAILED, run("check", "me/app"));
        assertTrue(err.toString().contains("見つかりません"), err::toString);
    }

    @Test
    void 読めない予定は_表の下で伝える() {
        yaml = "on: { schedule: [ { cron: '@daily' } ] }";
        assertEquals(Main.PROBLEM, run("check", "me/app", "--fail-on-missed"));
        assertTrue(out.toString().contains("! job.yml: GitHub Actions は @daily の書き方に対応していません"), out::toString);
    }

    @Test
    void 使い方の間違いは断る() {
        assertEquals(Main.USAGE, run("check"));
        assertEquals(Main.USAGE, run("check", "not-a-repo"));
        assertEquals(Main.USAGE, run("check", "me/.."));
        assertEquals(Main.USAGE, run("check", "me/app", "--days=0"));
        assertEquals(Main.USAGE, run("check", "me/app", "--late=soon"));
        assertTrue(requests.isEmpty());
    }

    @Test
    void 抜けたら一度だけ知らせ_動いたらもう一度知らせる() {
        runs.add("2026-12-07T00:01:00Z");
        assertEquals(Main.OK, notifyRun());
        assertEquals(1, notices.size());
        assertEquals("secret-topic", notices.getFirst().path("topic").asText());
        assertEquals("定期実行が抜けています: job.yml", notices.getFirst().path("title").asText());
        assertEquals("me/app: 12/7(月) 06:00 の予定から、11 回続けて動いていません。", notices.getFirst().path("message").asText());

        assertEquals(Main.OK, notifyRun());
        assertEquals(1, notices.size());

        now = "2026-12-10T07:00:00Z";
        runs.add("2026-12-10T06:30:00Z");
        assertEquals(Main.OK, notifyRun());
        assertEquals("また動いています: job.yml", notices.getLast().path("title").asText());
        assertEquals(Main.OK, notifyRun());
        assertEquals(2, notices.size());
    }

    @Test
    void 届かなかった知らせは_次に送り直す() {
        ntfyStatus = 500;
        assertEquals(Main.FAILED, notifyRun());
        assertFalse(err.toString().contains("secret-topic"));
        ntfyStatus = 200;
        assertEquals(Main.OK, notifyRun());
        assertEquals(2, notices.size());
    }

    @Test
    void 試すだけなら_送らず覚えもしない() {
        env.remove("TENKO_NTFY_URL");
        assertEquals(Main.USAGE, notifyRun());
        Path file = directory.resolve("state.json");
        assertEquals(Main.OK, run("notify", "me/app", "--dry-run", "--state=" + file));
        assertTrue(out.toString().contains("定期実行が抜けています"), out::toString);
        assertTrue(notices.isEmpty());
        assertFalse(Files.exists(file));
    }

    @Test
    void 知らせる先の形が違えば_中身を出さずに断る() {
        for (String bad : List.of("secret-topic", "ftp://example.com/secret-topic", "https://ntfy.sh/", "https://ntfy.sh/a b", "https://ntfy.sh/x/secret-topic")) {
            env.put("TENKO_NTFY_URL", bad);
            assertEquals(Main.USAGE, notifyRun());
            assertFalse(err.toString().contains("secret-topic"), err::toString);
        }
    }
}
