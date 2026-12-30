package io.github.haradasn.tenko;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** ひとつのリポジトリを調べた結果。 */
public record Report(Repository repository, Instant since, Instant until, List<Result> results) {

    /** ワークフローひとつ分の結果。 */
    public sealed interface Result {
        GitHubClient.Workflow workflow();
    }

    /**
     * 点呼できたワークフロー。
     *
     * @param longestGap 実行と実行のあいだが、いちばん空いた長さ。最後の実行から調べた時刻までも含む
     */
    public record Checked(
            GitHubClient.Workflow workflow, List<Schedule> schedules, RollCall rollCall, Duration longestGap)
            implements Result {}

    /** 予定を読めなかったワークフロー。 */
    public record Unreadable(GitHubClient.Workflow workflow, String reason) implements Result {}

    public List<Checked> checked() {
        return results.stream()
                .filter(Checked.class::isInstance)
                .map(Checked.class::cast)
                .toList();
    }

    /** 抜け、GitHub による自動停止、読めない予定のどれかがあるか。 */
    public boolean hasProblem() {
        return results.stream().anyMatch(result -> switch (result) {
            case Checked c -> c.workflow().disabledByGitHub() || c.rollCall().count(RollCall.Status.MISSED) > 0;
            case Unreadable u -> true;
        });
    }
}
