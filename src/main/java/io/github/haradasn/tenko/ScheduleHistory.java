package io.github.haradasn.tenko;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 予定の移り変わり。途中で cron 式を変えたワークフローでも、その時々の予定で数えるために使う。
 */
public record ScheduleHistory(List<Version> versions) {

    /** {@code since} から有効だった予定。 */
    public record Version(Instant since, List<Schedule> schedules) {}

    public ScheduleHistory {
        versions = versions.stream().sorted(Comparator.comparing(Version::since)).toList();
    }

    /**
     * {@code from} 以上 {@code to} 未満の予定時刻を、早い順に返す。
     *
     * <p>複数の cron が同じ時刻を指すと、GitHub はそれぞれを別に起動するので、重複は残す。
     */
    public List<Instant> between(Instant from, Instant to) {
        List<Instant> times = new ArrayList<>();
        for (int i = 0; i < versions.size(); i++) {
            Version version = versions.get(i);
            Instant start = later(from, version.since());
            Instant end = i + 1 < versions.size() ? earlier(to, versions.get(i + 1).since()) : to;
            if (start.isBefore(end)) {
                version.schedules().forEach(schedule -> times.addAll(schedule.between(start, end)));
            }
        }
        times.sort(Comparator.naturalOrder());
        return List.copyOf(times);
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant earlier(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
