package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ScheduleTest {

    private static List<Instant> between(String cron, String zone, String from, String to) {
        return new Schedule(CronExpression.parse(cron), ZoneId.of(zone))
                .between(Instant.parse(from), Instant.parse(to));
    }

    private static List<Instant> instants(String... times) {
        return Stream.of(times).map(Instant::parse).toList();
    }

    @Test
    void 始まりは含み_終わりは含まない() {
        assertEquals(
                instants("2026-12-01T00:00:00Z", "2026-12-01T01:00:00Z"),
                between("0 * * * *", "UTC", "2026-12-01T00:00:00Z", "2026-12-01T02:00:00Z"));
    }

    @Test
    void タイムゾーンの時刻で数える() {
        assertEquals(
                instants("2026-12-06T23:30:00Z"),
                between("30 8 * * MON", "Asia/Tokyo", "2026-12-05T00:00:00Z", "2026-12-08T00:00:00Z"));
    }

    @Test
    void 夏時間で存在しない時刻は_次にある時刻へ進む() {
        // 2027年3月14日のニューヨークは、2:00 の次が 3:00（= 7:00 UTC）
        assertEquals(
                instants("2027-03-13T07:30:00Z", "2027-03-14T07:00:00Z", "2027-03-15T06:30:00Z"),
                between("30 2 * * *", "America/New_York", "2027-03-13T00:00:00Z", "2027-03-16T00:00:00Z"));
    }

    @Test
    void 夏時間で同じ時刻に重なった予定は_一回に数える() {
        // 2:00, 2:30, 3:00 がすべて 3:00 になる
        assertEquals(
                instants("2027-03-14T07:00:00Z", "2027-03-14T07:30:00Z"),
                between("*/30 2,3 * * *", "America/New_York", "2027-03-14T00:00:00Z", "2027-03-15T00:00:00Z"));
    }

    @Test
    void 夏時間の終わりで二回ある時刻は_一回目だけを数える() {
        assertEquals(
                instants("2026-11-01T05:30:00Z"),
                between("30 1 * * *", "America/New_York", "2026-11-01T00:00:00Z", "2026-11-02T00:00:00Z"));
    }
}
