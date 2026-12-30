package io.github.haradasn.tenko;

import io.github.haradasn.tenko.GitHubClient.Workflow;
import java.io.IOException;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** コマンドの入口。 */
@Command(
        name = "tenko",
        version = "tenko 0.1.0",
        description = "GitHub Actions の定期実行が、予定どおり動いたかを数えます。")
public final class Main {

    static final int OK = 0;
    static final int PROBLEM = 1;
    static final int USAGE = 2;
    static final int FAILED = 3;

    private final Map<String, String> env;
    private final Clock clock;
    private final URI api;

    @Spec
    private CommandSpec spec;

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "使い方を出す")
    private boolean help;

    @Option(names = {"-V", "--version"}, versionHelp = true, description = "版を出す")
    private boolean version;

    Main(Map<String, String> env, Clock clock, URI api) {
        this.env = env;
        this.clock = clock;
        this.api = api;
    }

    public static void main(String[] args) {
        CommandLine cli = commandLine(new Main(System.getenv(), Clock.systemUTC(), GitHubClient.PUBLIC_API));
        cli.setOut(new PrintWriter(readable(System.out), true));
        cli.setErr(new PrintWriter(readable(System.err), true));
        System.exit(cli.execute(args));
    }

    /** cron から動かすと文字コードが ASCII になり、日本語が ? になる。そのときは UTF-8 で書く。 */
    private static PrintStream readable(PrintStream stream) {
        return stream.charset().newEncoder().canEncode('点')
                ? stream
                : new PrintStream(stream, true, StandardCharsets.UTF_8);
    }

    static CommandLine commandLine(Main main) {
        CommandLine cli = new CommandLine(main)
                .setUsageHelpWidth(100)
                .registerConverter(Duration.class, new DurationConverter())
                .registerConverter(ZoneId.class, ZoneId::of)
                .registerConverter(Repository.class, text -> {
                    try {
                        return Repository.parse(text);
                    } catch (IllegalArgumentException e) {
                        throw new CommandLine.TypeConversionException(e.getMessage());
                    }
                });
        cli.setExecutionExceptionHandler((e, command, result) -> {
            if (e instanceof GitHubException || e instanceof IOException) {
                command.getErr().println("エラー: " + e.getMessage());
                return FAILED;
            }
            throw e;
        });
        return cli;
    }

    /** どちらのコマンドでも使う指定。 */
    static final class Common {
        @Option(names = {"-h", "--help"}, usageHelp = true, description = "使い方を出す")
        boolean help;

        @Parameters(arity = "1..*", paramLabel = "OWNER/REPO", description = "調べるリポジトリ")
        List<Repository> repositories;

        @Option(names = "--days", defaultValue = "14", paramLabel = "DAYS", description = "何日前から数えるか（1〜90、既定: ${DEFAULT-VALUE}）")
        int days;

        @Option(names = "--workflow", paramLabel = "FILE", description = "このワークフローだけを調べる（例: uptime.yml。何度でも書ける）")
        List<String> workflows = List.of();

        @Option(names = "--late", defaultValue = "30m", paramLabel = "LENGTH", description = "これより遅れたら「遅れ」（既定: ${DEFAULT-VALUE}）")
        Duration late;

        @Option(names = "--give-up", defaultValue = "24h", paramLabel = "LENGTH", description = "これだけ待っても動かなければ「抜け」（既定: ${DEFAULT-VALUE}）")
        Duration giveUp;

        @Option(names = "--timezone", paramLabel = "ZONE", description = "表示に使うタイムゾーン（既定: このコンピューターの設定）")
        ZoneId zone = ZoneId.systemDefault();
    }

    @Command(name = "check", description = "予定と実績を比べて、表で出します。")
    int check(
            @Mixin Common common,
            @Option(names = "--list", description = "抜けた回の予定時刻も並べる") boolean list,
            @Option(names = "--json", description = "JSON で出す") boolean asJson,
            @Option(names = "--fail-on-missed", description = "抜けがあれば終了コード 1 で終わる") boolean failOnMissed) {
        PrintWriter out = spec.commandLine().getOut();
        Inspection inspection = inspect(common);
        if (asJson) {
            out.println(new JsonReport().render(inspection.reports()));
        } else {
            TextReport text = new TextReport(common.zone, list);
            String all = String.join("\n", inspection.reports().stream().map(text::render).toList());
            // 改行は、動かしている OS のものにそろえる
            all.stripTrailing().lines().forEach(out::println);
        }
        out.flush();
        if (inspection.failed()) {
            return FAILED;
        }
        return failOnMissed && inspection.reports().stream().anyMatch(Report::hasProblem) ? PROBLEM : OK;
    }

    @Command(
            name = "notify",
            description = "動かなくなっていたら、ntfy でスマホに知らせます。同じ異常は一度だけ知らせ、直ったらもう一度知らせます。")
    int notify(
            @Mixin Common common,
            @Option(names = "--state", paramLabel = "FILE", description = "知らせ済みの異常を覚えておくファイル（既定: ~/.local/state/tenko/state.json）")
                    Path state,
            @Option(names = "--dry-run", description = "送らずに、送る内容だけを出す") boolean dryRun)
            throws IOException, InterruptedException {
        Ntfy ntfy = dryRun ? null : ntfy();
        PrintWriter out = spec.commandLine().getOut();
        StateFile file = new StateFile(state != null ? state : defaultState());
        Map<String, Alerts.Kind> known = file.read();
        Alerts alerts = new Alerts(common.zone);
        Inspection inspection = inspect(common);
        for (Report report : inspection.reports()) {
            for (Alerts.Change change : alerts.decide(report, known)) {
                if (change.message() != null) {
                    out.println(change.message().title() + "\n  " + change.message().body());
                    out.flush();
                }
                if (!dryRun) {
                    if (change.message() != null) {
                        ntfy.send(change.message());
                    }
                    // 届いた分だけを覚える。途中で失敗したら、残りは次に動かしたときに送る
                    change.applyTo(known);
                    file.write(known);
                }
            }
        }
        return inspection.failed() ? FAILED : OK;
    }

    private record Inspection(List<Report> reports, boolean failed) {}

    /** ひとつのリポジトリを読めなくても、残りは調べる。 */
    private Inspection inspect(Common common) {
        if (common.days < 1 || common.days > 90) {
            throw new ParameterException(spec.commandLine(), "--days は 1〜90 で書きます");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant since = now.minus(Duration.ofDays(common.days));
        String token = env.getOrDefault("GITHUB_TOKEN", env.get("GH_TOKEN"));
        Inspector inspector =
                new Inspector(new GitHubClient(api, token), new RollCall.Limits(common.late, common.giveUp));
        Predicate<Workflow> filter =
                workflow -> common.workflows.isEmpty() || common.workflows.contains(workflow.fileName());
        List<Report> reports = new ArrayList<>();
        boolean failed = false;
        for (Repository repository : common.repositories) {
            try {
                reports.add(inspector.inspect(repository, since, now, filter));
            } catch (GitHubException e) {
                spec.commandLine().getErr().println("エラー: " + e.getMessage());
                failed = true;
            }
        }
        return new Inspection(reports, failed);
    }

    private Ntfy ntfy() {
        String url = env.get("TENKO_NTFY_URL");
        if (url == null || url.isBlank()) {
            throw new ParameterException(spec.commandLine(), "知らせる先を、環境変数 TENKO_NTFY_URL に入れてください（試すだけなら --dry-run）");
        }
        try {
            return Ntfy.of(url);
        } catch (IllegalArgumentException e) {
            throw new ParameterException(spec.commandLine(), e.getMessage());
        }
    }

    private Path defaultState() {
        String base = env.get("XDG_STATE_HOME");
        Path directory = base == null || base.isBlank()
                ? Path.of(System.getProperty("user.home"), ".local", "state")
                : Path.of(base);
        return directory.resolve("tenko").resolve("state.json");
    }

    /** {@code 30m}、{@code 6h}、{@code 1d} のような書き方を読む。 */
    static final class DurationConverter implements ITypeConverter<Duration> {
        private static final Pattern FORM = Pattern.compile("([0-9]{1,5})([mhd])");

        @Override
        public Duration convert(String text) {
            Matcher matcher = FORM.matcher(text);
            if (!matcher.matches()) {
                throw new CommandLine.TypeConversionException("長さは 30m、6h、1d のように書きます: \"%s\"".formatted(text));
            }
            long amount = Long.parseLong(matcher.group(1));
            return switch (matcher.group(2)) {
                case "m" -> Duration.ofMinutes(amount);
                case "h" -> Duration.ofHours(amount);
                default -> Duration.ofDays(amount);
            };
        }
    }
}
