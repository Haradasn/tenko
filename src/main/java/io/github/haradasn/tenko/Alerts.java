package io.github.haradasn.tenko;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 知らせることを決める。
 *
 * <p>同じ異常は一度だけ知らせ、直ったらもう一度だけ知らせる。
 */
public final class Alerts {

    private final ZoneId zone;

    /** @param zone 知らせの中の時刻に使うタイムゾーン */
    public Alerts(ZoneId zone) {
        this.zone = zone;
    }

    /** 異常の種類。 */
    public enum Kind {
        MISSED,
        DISABLED,
        UNREADABLE
    }

    /** 知らせひとつ。 */
    public record Message(String title, String body) {}

    /**
     * 状態の変化ひとつ。
     *
     * @param key {@code owner/name:ファイルのパス}
     * @param kind 新しく始まった異常。なくなったのなら null
     * @param message 送る知らせ。黙って忘れるだけなら null
     */
    public record Change(String key, Kind kind, Message message) {

        /** 知らせ終えた変化を、覚えておく状態に反映する。 */
        public void applyTo(Map<String, Kind> state) {
            if (kind == null) {
                state.remove(key);
            } else {
                state.put(key, kind);
            }
        }
    }

    /**
     * @param report 今回の結果
     * @param known 前回までに知らせて、まだ直っていない異常。ほかのリポジトリの分が入っていてもよい
     */
    public List<Change> decide(Report report, Map<String, Kind> known) {
        List<Change> changes = new ArrayList<>();
        for (Report.Result result : report.results()) {
            String key = report.repository() + ":" + result.workflow().path();
            Change problem = problem(report, result, key);
            Kind before = known.get(key);
            if (problem != null) {
                if (problem.kind() != before) {
                    changes.add(problem);
                }
            } else if (before != null && recovered(result)) {
                changes.add(new Change(key, null, new Message(
                        "また動いています: " + result.workflow().fileName(), recoveredBody(report, result))));
            } else if (before != null && !result.workflow().active()) {
                // 人が止めたのなら、もう知らせることはない
                changes.add(new Change(key, null, null));
            }
        }
        return List.copyOf(changes);
    }

    /** いま続いている異常。なければ null。 */
    private Change problem(Report report, Report.Result result, String key) {
        String name = result.workflow().fileName();
        String repo = report.repository().toString();
        if (result.workflow().disabledByGitHub()) {
            return new Change(key, Kind.DISABLED, new Message(
                    "定期実行が止められました: " + name,
                    "%s: リポジトリに60日間動きがなく、GitHub が自動で止めました。Actions の画面で有効に戻せます。".formatted(repo)));
        }
        if (!result.workflow().active()) {
            return null;
        }
        return switch (result) {
            case Report.Unreadable unreadable -> new Change(key, Kind.UNREADABLE, new Message(
                    "予定を読めません: " + name,
                    "%s: %s".formatted(repo, unreadable.reason())));
            case Report.Checked checked -> {
                List<RollCall.Entry> silence = checked.rollCall().silence();
                yield silence.isEmpty() ? null : new Change(key, Kind.MISSED, new Message(
                        "定期実行が抜けています: " + name,
                        "%s: %s の予定から、%d 回続けて動いていません。"
                                .formatted(repo, time(silence.getFirst().due()), silence.size())));
            }
        };
    }

    /** 予定が残っているうえで、いちばん新しい予定まわりが動いていれば「直った」とする。 */
    private static boolean recovered(Report.Result result) {
        return result.workflow().active()
                && result instanceof Report.Checked checked
                && checked.rollCall().silence().isEmpty()
                && checked.rollCall().ran() > 0;
    }

    private String recoveredBody(Report report, Report.Result result) {
        Instant last = ((Report.Checked) result).rollCall().entries().stream()
                .map(RollCall.Entry::ranAt)
                .filter(at -> at != null)
                .max(Instant::compareTo)
                .orElseThrow();
        return "%s: %s に動きました。".formatted(report.repository(), time(last));
    }

    private String time(Instant time) {
        return Format.time(time, zone);
    }
}
