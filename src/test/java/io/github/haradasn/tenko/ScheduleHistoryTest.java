package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ScheduleHistoryTest {

    private static ScheduleHistory.Version version(String since, String... crons) {
        return new ScheduleHistory.Version(Instant.parse(since), Stream.of(crons)
                .map(cron -> new Schedule(CronExpression.parse(cron), ZoneOffset.UTC))
                .toList());
    }

    private static List<String> between(ScheduleHistory history, String from, String to) {
        return history.between(Instant.parse(from), Instant.parse(to)).stream().map(Instant::toString).toList();
    }

    @Test
    void 途中で変えた予定は_その時々の版で数える() {
        // GitHub は新しい順に返すので、順番が逆でも同じ結果になること
        ScheduleHistory history = new ScheduleHistory(List.of(
                version("2026-12-03T00:00:00Z"),
                version("2026-12-02T06:00:00Z", "0 12 * * *"),
                version("2026-12-01T06:00:00Z", "0 5,7 * * *")));
        assertEquals(
                List.of("2026-12-01T07:00:00Z", "2026-12-02T05:00:00Z", "2026-12-02T12:00:00Z"),
                between(history, "2026-12-01T00:00:00Z", "2026-12-05T00:00:00Z"));
    }

    @Test
    void 同じ時刻を指すcronは_それぞれ数える() {
        ScheduleHistory history = new ScheduleHistory(List.of(version("2026-01-01T00:00:00Z", "0 0 * * *", "0 0 1 * *")));
        assertEquals(
                List.of("2026-12-01T00:00:00Z", "2026-12-01T00:00:00Z", "2026-12-02T00:00:00Z"),
                between(history, "2026-12-01T00:00:00Z", "2026-12-03T00:00:00Z"));
    }
}
