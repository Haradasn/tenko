package io.github.haradasn.tenko;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/** GitHub の REST API を読むだけのクライアント。使うのは GET だけ。 */
public final class GitHubClient {

    public static final URI PUBLIC_API = URI.create("https://api.github.com");

    private static final int PER_PAGE = 100;
    /** 実行履歴は、ひとつの絞り込みにつき1,000件までしか返らない。 */
    private static final int MAX_RUNS_PER_QUERY = 1000;

    private final URI api;
    private final String token;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            // 転送先にトークンを渡さないよう、リダイレクトは追わない
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    /** @param token なければ null。公開リポジトリならなくても読める */
    public GitHubClient(URI api, String token) {
        this.api = api;
        this.token = token == null || token.isBlank() ? null : token.strip();
    }

    public record Workflow(String name, String path, String state, Instant updatedAt) {

        /** 画面に出す短い名前。例: {@code uptime.yml} */
        public String fileName() {
            return path.substring(path.lastIndexOf('/') + 1);
        }

        /** 動いているワークフローか。 */
        public boolean active() {
            return state.equals("active");
        }

        /** 60日間リポジトリに動きがなく、GitHub が自動で止めたか。 */
        public boolean disabledByGitHub() {
            return state.equals("disabled_inactivity");
        }
    }

    public record Commit(String sha, Instant committedAt) {}

    public List<Workflow> workflows(Repository repo) {
        List<Workflow> workflows = new ArrayList<>();
        for (int page = 1; ; page++) {
            JsonNode items = get(repo, "/actions/workflows?per_page=%d&page=%d".formatted(PER_PAGE, page))
                    .path("workflows");
            for (JsonNode item : items) {
                String path = item.path("path").asText();
                // Dependabot などの、ファイルのないワークフローを除く
                if (path.startsWith(".github/workflows/")) {
                    workflows.add(new Workflow(
                            item.path("name").asText(),
                            path,
                            item.path("state").asText(),
                            instant(item.path("updated_at"))));
                }
            }
            if (items.size() < PER_PAGE) {
                return workflows;
            }
        }
    }

    /** ファイルの中身を返す。その時点でファイルがなければ空。 */
    public Optional<String> file(Repository repo, String path, String ref) {
        String query = ref == null ? "" : "?ref=" + encode(ref);
        HttpResponse<String> response =
                send(repo, "/contents/" + encodePath(path) + query, "application/vnd.github.raw+json");
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        return Optional.of(requireOk(repo, response).body());
    }

    /**
     * 既定ブランチでファイルを変えたコミットを、新しい順に返す。
     * {@code since} の時点で有効だった版も数えられるよう、それより前のコミットもひとつ含める。
     */
    public List<Commit> commits(Repository repo, String path, Instant since) {
        List<Commit> commits = new ArrayList<>();
        for (int page = 1; ; page++) {
            JsonNode items = get(repo, "/commits?path=%s&per_page=%d&page=%d".formatted(encode(path), PER_PAGE, page));
            for (JsonNode item : items) {
                Commit commit = new Commit(
                        item.path("sha").asText(),
                        instant(item.path("commit").path("committer").path("date")));
                commits.add(commit);
                if (commit.committedAt().isBefore(since)) {
                    return commits;
                }
            }
            if (items.size() < PER_PAGE) {
                return commits;
            }
        }
    }

    /** 定期実行で動いた時刻を、早い順に返す。再実行しても、最初に動いた時刻のまま。 */
    public List<Instant> scheduledRuns(Repository repo, Workflow workflow, Instant from, Instant to) {
        List<Instant> runs = new ArrayList<>();
        collectRuns(repo, workflow, from.truncatedTo(ChronoUnit.SECONDS), to.truncatedTo(ChronoUnit.SECONDS), runs);
        return runs.stream().sorted().toList();
    }

    private void collectRuns(Repository repo, Workflow workflow, Instant from, Instant to, List<Instant> runs) {
        String query = "/actions/workflows/%s/runs?event=schedule&created=%s&per_page=%d&page="
                .formatted(encode(workflow.fileName()), encode(from + ".." + to), PER_PAGE);
        JsonNode first = get(repo, query + 1);
        int total = first.path("total_count").asInt();
        if (total > MAX_RUNS_PER_QUERY && Duration.between(from, to).toSeconds() > 1) {
            // 期間を半分にして読み直す。範囲は両端を含むので、1秒ずらして重ならないようにする
            Instant middle = from.plusSeconds(Duration.between(from, to).toSeconds() / 2);
            collectRuns(repo, workflow, from, middle, runs);
            collectRuns(repo, workflow, middle.plusSeconds(1), to, runs);
            return;
        }
        addRuns(first, runs);
        for (int page = 2; (page - 1) * PER_PAGE < total; page++) {
            addRuns(get(repo, query + page), runs);
        }
    }

    private static void addRuns(JsonNode response, List<Instant> runs) {
        for (JsonNode run : response.path("workflow_runs")) {
            runs.add(instant(run.path("created_at")));
        }
    }

    private JsonNode get(Repository repo, String pathAndQuery) {
        HttpResponse<String> response = requireOk(repo, send(repo, pathAndQuery, "application/vnd.github+json"));
        try {
            return json.readTree(response.body());
        } catch (JsonProcessingException e) {
            throw new GitHubException("%s: GitHub の返事を読めませんでした".formatted(repo), e);
        }
    }

    private HttpResponse<String> send(Repository repo, String pathAndQuery, String accept) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("%s/repos/%s%s".formatted(api, repo, pathAndQuery)))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", accept)
                .header("User-Agent", "tenko")
                .header("X-GitHub-Api-Version", "2022-11-28");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        try {
            return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new GitHubException("%s: GitHub につながりませんでした（%s）".formatted(repo, e.getMessage()), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubException("%s: 途中で止められました".formatted(repo), e);
        }
    }

    private HttpResponse<String> requireOk(Repository repo, HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 200) {
            return response;
        }
        if (response.headers().firstValue("x-ratelimit-remaining").filter("0"::equals).isPresent()
                || status == 429) {
            String hint = token == null ? "。GITHUB_TOKEN を渡すと上限が上がります" : "";
            throw new GitHubException("%s: GitHub API の回数の上限に達しました%s".formatted(repo, hint));
        }
        throw new GitHubException(switch (status) {
            case 401 -> "%s: トークンが正しくないか、期限が切れています".formatted(repo);
            case 403 -> "%s: 読む権限がありません".formatted(repo);
            case 404 -> "%s: 見つかりません。非公開なら、読めるトークンが要ります".formatted(repo);
            case 301, 302, 307, 308 -> "%s: リポジトリの名前が変わっています。新しい名前で指定してください".formatted(repo);
            default -> "%s: GitHub が %d を返しました".formatted(repo, status);
        });
    }

    private static Instant instant(JsonNode node) {
        return OffsetDateTime.parse(node.asText()).toInstant();
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String encodePath(String path) {
        return Arrays.stream(path.split("/")).map(GitHubClient::encode).collect(Collectors.joining("/"));
    }
}
