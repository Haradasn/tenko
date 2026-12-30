package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.haradasn.tenko.Alerts.Change;
import io.github.haradasn.tenko.Alerts.Kind;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class AlertsTest {

    private static final String KEY = "me/app:.github/workflows/job.yml";
    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");
    private static final RollCall.Limits LIMITS = new RollCall.Limits(Duration.ofMinutes(30), Duration.ofHours(24));

    private final Alerts alerts = new Alerts(ZoneId.of("Asia/Tokyo"));

    private static GitHubClient.Workflow workflow(String state) {
        return new GitHubClient.Workflow("job", ".github/workflows/job.yml", state, NOW);
    }

    private static Report report(Report.Result result) {
        return new Report(new Repository("me", "app"), NOW.minus(Duration.ofDays(14)), NOW, List.of(result));
    }

    /** 12月7日、8日、9日の 0:00 (UTC) に予定がある。 */
    private static Report ran(String state, String... runs) {
        List<Instant> due = List.of(
                Instant.parse("2026-12-07T00:00:00Z"),
                Instant.parse("2026-12-08T00:00:00Z"),
                Instant.parse("2026-12-09T00:00:00Z"));
        RollCall rollCall = RollCall.take(due, Stream.of(runs).map(Instant::parse).toList(), NOW, LIMITS);
        return report(new Report.Checked(workflow(state), List.of(), rollCall, Duration.ZERO));
    }

    @Test
    void 動かなくなったら知らせる() {
        List<Change> changes = alerts.decide(ran("active", "2026-12-07T00:05:00Z"), Map.of());
        assertEquals(1, changes.size());
        assertEquals(Kind.MISSED, changes.getFirst().kind());
        assertEquals(KEY, changes.getFirst().key());
        assertEquals("定期実行が抜けています: job.yml", changes.getFirst().message().title());
        assertEquals("me/app: 12/8(火) 09:00 の予定から、2 回続けて動いていません。", changes.getFirst().message().body());
    }

    @Test
    void 同じ異常は二度知らせない() {
        assertTrue(alerts.decide(ran("active", "2026-12-07T00:05:00Z"), Map.of(KEY, Kind.MISSED)).isEmpty());
    }

    @Test
    void 途中が抜けても_そのあと動いていれば知らせない() {
        assertTrue(alerts.decide(ran("active", "2026-12-09T03:00:00Z"), Map.of()).isEmpty());
    }

    @Test
    void また動いたら知らせて忘れる() {
        Change change = alerts.decide(ran("active", "2026-12-09T03:00:00Z"), Map.of(KEY, Kind.MISSED)).getFirst();
        assertNull(change.kind());
        assertEquals("また動いています: job.yml", change.message().title());
        assertEquals("me/app: 12/9(水) 12:00 に動きました。", change.message().body());
    }

    @Test
    void GitHubが止めたら_抜けとは別に知らせる() {
        Change change = alerts.decide(ran("disabled_inactivity"), Map.of(KEY, Kind.MISSED)).getFirst();
        assertEquals(Kind.DISABLED, change.kind());
        assertTrue(change.message().title().startsWith("定期実行が止められました"));
    }

    @Test
    void 人が止めたら_黙って忘れる() {
        assertTrue(alerts.decide(ran("disabled_manually"), Map.of()).isEmpty());
        Change change = alerts.decide(ran("disabled_manually"), Map.of(KEY, Kind.MISSED)).getFirst();
        assertNull(change.kind());
        assertNull(change.message());
    }

    @Test
    void 予定を読めなければ知らせる() {
        Report report = report(new Report.Unreadable(workflow("active"), "だめな式"));
        Change change = alerts.decide(report, Map.of()).getFirst();
        assertEquals(Kind.UNREADABLE, change.kind());
        assertEquals("me/app: だめな式", change.message().body());
    }
}
