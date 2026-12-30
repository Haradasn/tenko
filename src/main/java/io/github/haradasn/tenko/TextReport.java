package io.github.haradasn.tenko;

import io.github.haradasn.tenko.RollCall.Status;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** 調べた結果を、読むための表にする。 */
final class TextReport {

    private static final List<String> HEADER = List.of("ワークフロー", "予定", "動いた", "遅れ", "抜け", "待ち", "遅れの中央値", "最長の空き");

    private final ZoneId zone;
    private final boolean listMissed;

    TextReport(ZoneId zone, boolean listMissed) {
        this.zone = zone;
        this.listMissed = listMissed;
    }

    String render(Report report) {
        StringBuilder out = new StringBuilder();
        out.append("%s  %s 〜 %s (%s)\n".formatted(
                report.repository(),
                Format.time(report.since(), zone),
                Format.time(report.until(), zone),
                zone));
        if (report.results().isEmpty()) {
            return out.append("  定期実行のワークフローはありません\n").toString();
        }
        if (!report.checked().isEmpty()) {
            table(report, out);
        }
        for (Report.Result result : report.results()) {
            switch (result) {
                case Report.Checked checked -> notes(checked, out);
                case Report.Unreadable unreadable -> out.append("  ! %s: %s\n"
                        .formatted(unreadable.workflow().fileName(), unreadable.reason()));
            }
        }
        return out.toString();
    }

    private void table(Report report, StringBuilder out) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(HEADER);
        report.checked().forEach(checked -> rows.add(row(checked)));
        int[] widths = new int[HEADER.size()];
        for (List<String> row : rows) {
            for (int i = 0; i < widths.length; i++) {
                widths[i] = Math.max(widths[i], Format.width(row.get(i)));
            }
        }
        for (List<String> row : rows) {
            StringBuilder line = new StringBuilder("  ").append(Format.left(row.get(0), widths[0]));
            for (int i = 1; i < widths.length; i++) {
                line.append("  ").append(Format.right(row.get(i), widths[i]));
            }
            out.append(line).append('\n');
        }
    }

    private static List<String> row(Report.Checked checked) {
        RollCall rollCall = checked.rollCall();
        return List.of(
                checked.workflow().fileName(),
                String.valueOf(rollCall.entries().size()),
                String.valueOf(rollCall.ran()),
                String.valueOf(rollCall.count(Status.LATE)),
                String.valueOf(rollCall.count(Status.MISSED)),
                String.valueOf(rollCall.count(Status.WAITING)),
                rollCall.medianDelay().map(Format::duration).orElse("-"),
                checked.longestGap().equals(Duration.ZERO) ? "-" : Format.duration(checked.longestGap()));
    }

    private void notes(Report.Checked checked, StringBuilder out) {
        String name = checked.workflow().fileName();
        if (checked.workflow().disabledByGitHub()) {
            out.append("  ! %s: リポジトリに60日間動きがなく、GitHub が止めています\n".formatted(name));
        } else if (!checked.workflow().active()) {
            out.append("  - %s: %s に止められています\n"
                    .formatted(name, Format.time(checked.workflow().updatedAt(), zone)));
        }
        if (!checked.rollCall().unplanned().isEmpty()) {
            out.append("  - %s: どの予定にも当てはまらない実行が %d 回ありました\n"
                    .formatted(name, checked.rollCall().unplanned().size()));
        }
        if (listMissed) {
            for (RollCall.Entry entry : checked.rollCall().entries()) {
                if (entry.status() == Status.MISSED) {
                    out.append("  抜け %s  %s\n".formatted(name, Format.time(entry.due(), zone)));
                }
            }
        }
    }
}
