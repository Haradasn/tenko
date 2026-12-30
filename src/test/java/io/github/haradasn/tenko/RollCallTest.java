package io.github.haradasn.tenko;

import static io.github.haradasn.tenko.RollCall.Status.LATE;
import static io.github.haradasn.tenko.RollCall.Status.MISSED;
import static io.github.haradasn.tenko.RollCall.Status.ON_TIME;
import static io.github.haradasn.tenko.RollCall.Status.WAITING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RollCallTest {

    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    private static final RollCall.Limits LIMITS = new RollCall.Limits(Duration.ofMinutes(30), Duration.ofHours(6));

    /** 始まりからの分で書いた時刻。 */
    private static List<Instant> at(int... minutes) {
        return IntStream.of(minutes).mapToObj(m -> START.plusSeconds(m * 60L)).toList();
    }

    private static RollCall take(List<Instant> due, List<Instant> runs, int nowMinutes) {
        return RollCall.take(due, runs, at(nowMinutes).getFirst(), LIMITS);
    }

    private static List<RollCall.Status> statuses(RollCall rollCall) {
        return rollCall.entries().stream().map(RollCall.Entry::status).toList();
    }

    @Test
    void 時間どおり_遅れ_抜け_待ちに分ける() {
        RollCall rollCall = take(at(0, 60, 120, 180, 240), at(5, 100, 185), 250);
        assertEquals(List.of(ON_TIME, LATE, MISSED, ON_TIME, WAITING), statuses(rollCall));
        assertEquals(3, rollCall.ran());
        assertEquals(Optional.of(Duration.ofMinutes(5)), rollCall.medianDelay());
    }

    @Test
    void 次の予定のあとに二回動いたら_一回は前の予定の分とみなす() {
        RollCall rollCall = take(at(0, 60), at(61, 62), 70);
        assertEquals(List.of(LATE, ON_TIME), statuses(rollCall));
    }

    @Test
    void 予定より前の実行は_予定に数えない() {
        RollCall rollCall = take(at(60), at(30, 61), 70);
        assertEquals(List.of(ON_TIME), statuses(rollCall));
        assertEquals(at(30), rollCall.unplanned());
    }

    @Test
    void あきらめる時間を過ぎたら抜けになる() {
        assertEquals(List.of(WAITING), statuses(take(at(0), at(), 359)));
        assertEquals(List.of(MISSED), statuses(take(at(0), at(), 360)));
    }

    @Test
    void 遅れの境目ちょうどは_時間どおりとする() {
        assertEquals(List.of(ON_TIME, LATE), statuses(take(at(0, 100), at(30, 131), 200)));
    }

    @Test
    void 止まっている並びは_最初のひとつが抜けと決まってから返す() {
        List<Instant> due = at(0, 60, 120);
        assertTrue(take(due, at(1), 61 + 358).silence().isEmpty());
        assertEquals(2, take(due, at(1), 60 + 360).silence().size());
        assertTrue(take(due, at(1, 121), 1000).silence().isEmpty());
        assertTrue(take(List.of(), at(), 1000).silence().isEmpty());
    }

    @Test
    void 期間より前の予定を除く() {
        RollCall rollCall = take(at(0, 60, 120), at(65, 121), 130).from(at(60).getFirst());
        assertEquals(at(60, 120), rollCall.entries().stream().map(RollCall.Entry::due).toList());
    }

    /**
     * 割り当て方の性質を、小さな例を総当たりした答えと比べて確かめる。
     * 「埋まる予定の数が最大で、そのうえで遅れの合計が最小」になっていること。
     */
    @Test
    void 割り当ては総当たりの最良と一致する() {
        Random random = new Random(20261230);
        for (int round = 0; round < 2000; round++) {
            List<Instant> due = randomTimes(random);
            List<Instant> runs = randomTimes(random);
            RollCall rollCall = take(due, runs, 100);
            long delay = rollCall.entries().stream()
                    .flatMap(e -> e.delay().stream())
                    .mapToLong(Duration::toMinutes)
                    .sum();
            long[] best = best(due, runs, 0, new boolean[due.size()]);
            assertEquals(best[0], rollCall.ran(), () -> "due=%s runs=%s".formatted(due, runs));
            assertEquals(best[1], delay, () -> "due=%s runs=%s".formatted(due, runs));
        }
    }

    private static List<Instant> randomTimes(Random random) {
        return random.ints(random.nextInt(6), 0, 12).sorted().mapToObj(m -> at(m).getFirst()).toList();
    }

    /** @return 埋まる予定の最大の数と、そのときの遅れの合計の最小（分） */
    private static long[] best(List<Instant> due, List<Instant> runs, int index, boolean[] used) {
        if (index == runs.size()) {
            return new long[] {0, 0};
        }
        long[] best = best(due, runs, index + 1, used);
        for (int i = 0; i < used.length; i++) {
            if (!used[i] && !due.get(i).isAfter(runs.get(index))) {
                used[i] = true;
                long[] rest = best(due, runs, index + 1, used);
                used[i] = false;
                long ran = rest[0] + 1;
                long delay = rest[1] + Duration.between(due.get(i), runs.get(index)).toMinutes();
                if (ran > best[0] || ran == best[0] && delay < best[1]) {
                    best = new long[] {ran, delay};
                }
            }
        }
        return best;
    }

    /** 公開リポジトリ Haradasn/keizai-map の uptime.yml の、本物の履歴。 */
    @Test
    void 本物の履歴では_三日間の24回のうち9回だけ動いていた() throws IOException, URISyntaxException {
        Instant since = Instant.parse("2026-12-27T01:00:00Z");
        Instant until = Instant.parse("2026-12-30T01:00:00Z");
        Path file = Path.of(getClass().getResource("/uptime-runs.txt").toURI());
        List<Instant> runs = new ArrayList<>(Files.readAllLines(file).stream().map(Instant::parse).toList());
        List<Instant> due = new Schedule(CronExpression.parse("17 */3 * * *"), ZoneOffset.UTC)
                .between(since.minus(Duration.ofDays(2)), until);
        RollCall rollCall = RollCall.take(due, runs, until, LIMITS).from(since);
        assertEquals(24, rollCall.entries().size());
        assertEquals(9, rollCall.ran());
        assertTrue(rollCall.unplanned().isEmpty());
    }
}
