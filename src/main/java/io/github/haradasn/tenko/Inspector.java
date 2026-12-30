package io.github.haradasn.tenko;

import io.github.haradasn.tenko.GitHubClient.Commit;
import io.github.haradasn.tenko.GitHubClient.Workflow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** リポジトリのワークフローを順に調べて、{@link Report} にまとめる。 */
public final class Inspector {

    /** 期間の直前の予定が遅れて動くことがあるので、突き合わせは少し前から始める。 */
    private static final Duration LOOKBACK = Duration.ofDays(2);

    private final GitHubClient github;
    private final RollCall.Limits limits;

    public Inspector(GitHubClient github, RollCall.Limits limits) {
        this.github = github;
        this.limits = limits;
    }

    public Report inspect(Repository repo, Instant since, Instant now, Predicate<Workflow> filter) {
        List<Report.Result> results = new ArrayList<>();
        for (Workflow workflow : github.workflows(repo)) {
            if (filter.test(workflow)) {
                inspect(repo, workflow, since, now).ifPresent(results::add);
            }
        }
        return new Report(repo, since, now, List.copyOf(results));
    }

    private Optional<Report.Result> inspect(Repository repo, Workflow workflow, Instant since, Instant now) {
        try {
            Optional<String> current = github.file(repo, workflow.path(), null);
            // 一覧には、もう消したワークフローも残る
            List<Schedule> schedules = current.map(WorkflowFile::schedules).orElse(List.of());
            if (schedules.isEmpty()) {
                return Optional.empty();
            }
            // 止められたワークフローは、止まった時刻までを数える
            Instant until = workflow.active() || workflow.updatedAt().isAfter(now) ? now : workflow.updatedAt();
            Instant from = since.minus(LOOKBACK);
            if (!from.isBefore(until)) {
                return Optional.of(new Report.Checked(
                        workflow, schedules, new RollCall(List.of(), List.of()), Duration.ZERO));
            }
            ScheduleHistory history = history(repo, workflow, from);
            List<Instant> runs = github.scheduledRuns(repo, workflow, from, now);
            RollCall rollCall = RollCall.take(history.between(from, until), runs, until, limits).from(since);
            if (!workflow.active()) {
                rollCall = rollCall.settled();
            }
            return Optional.of(
                    new Report.Checked(workflow, schedules, rollCall, longestGap(runs, since, until)));
        } catch (IllegalArgumentException e) {
            return Optional.of(new Report.Unreadable(workflow, e.getMessage()));
        }
    }

    private ScheduleHistory history(Repository repo, Workflow workflow, Instant from) {
        List<ScheduleHistory.Version> versions = new ArrayList<>();
        for (Commit commit : github.commits(repo, workflow.path(), from)) {
            List<Schedule> schedules = github.file(repo, workflow.path(), commit.sha())
                    .map(Inspector::schedulesOrNone)
                    .orElse(List.of());
            versions.add(new ScheduleHistory.Version(commit.committedAt(), schedules));
        }
        return new ScheduleHistory(versions);
    }

    /** 過去の版が壊れていたら、GitHub も動かせなかったはずなので、予定なしとして扱う。 */
    private static List<Schedule> schedulesOrNone(String yaml) {
        try {
            return WorkflowFile.schedules(yaml);
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    private static Duration longestGap(List<Instant> runs, Instant since, Instant until) {
        Duration longest = Duration.ZERO;
        for (int i = 0; i < runs.size(); i++) {
            Instant end = i + 1 < runs.size() ? runs.get(i + 1) : until;
            Duration gap = Duration.between(runs.get(i), end);
            if (end.isAfter(since) && gap.compareTo(longest) > 0) {
                longest = gap;
            }
        }
        return longest;
    }
}
