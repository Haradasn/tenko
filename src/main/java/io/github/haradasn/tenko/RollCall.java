package io.github.haradasn.tenko;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 点呼。予定時刻の一覧と、実際に動いた時刻の一覧を突き合わせる。
 *
 * <p>GitHub の実行履歴には「どの回の分か」が残らない。そこで、動いた時刻ごとに、
 * それより前でまだ埋まっていない予定のうち、いちばん近いものを割り当てる。
 * 埋まる予定の数がいちばん多くなり、そのうえで遅れの合計がいちばん小さくなる割り当てになる。
 */
public record RollCall(List<Entry> entries, List<Instant> unplanned) {

    public enum Status {
        /** 予定から {@link Limits#late()} 以内に動いた。 */
        ON_TIME,
        /** 動いたが、遅れた。 */
        LATE,
        /** 動かないまま次の予定が動いたか、{@link Limits#giveUp()} を過ぎた。 */
        MISSED,
        /** まだ動いていないが、遅れて動くかもしれない。いちばん新しい実行より後の予定だけがこうなる。 */
        WAITING
    }

    /** 予定ひとつ分の結果。動いていなければ {@code ranAt} は null。 */
    public record Entry(Instant due, Instant ranAt, Status status) {

        public Optional<Duration> delay() {
            return Optional.ofNullable(ranAt).map(at -> Duration.between(due, at));
        }
    }

    /**
     * @param late これより遅れて動いたら「遅れ」
     * @param giveUp これだけ待っても動かなければ「抜け」
     */
    public record Limits(Duration late, Duration giveUp) {}

    /**
     * @param due 予定時刻（早い順）
     * @param runs 動いた時刻（早い順）
     */
    public static RollCall take(List<Instant> due, List<Instant> runs, Instant now, Limits limits) {
        Map<Integer, Instant> ranAt = new HashMap<>();
        List<Instant> unplanned = new ArrayList<>();
        Deque<Integer> open = new ArrayDeque<>();
        int next = 0;
        for (Instant run : runs) {
            while (next < due.size() && !due.get(next).isAfter(run)) {
                open.push(next++);
            }
            if (open.isEmpty()) {
                unplanned.add(run);
            } else {
                ranAt.put(open.pop(), run);
            }
        }
        int lastRan = ranAt.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
        List<Entry> entries = new ArrayList<>(due.size());
        for (int i = 0; i < due.size(); i++) {
            entries.add(entry(due.get(i), ranAt.get(i), i < lastRan, now, limits));
        }
        return new RollCall(List.copyOf(entries), List.copyOf(unplanned));
    }

    private static Entry entry(Instant due, Instant ranAt, boolean overtaken, Instant now, Limits limits) {
        if (ranAt != null) {
            boolean late = Duration.between(due, ranAt).compareTo(limits.late()) > 0;
            return new Entry(due, ranAt, late ? Status.LATE : Status.ON_TIME);
        }
        boolean waiting = !overtaken && Duration.between(due, now).compareTo(limits.giveUp()) < 0;
        return new Entry(due, null, waiting ? Status.WAITING : Status.MISSED);
    }

    /** {@code since} より前の予定を除いた点呼を返す。 */
    public RollCall from(Instant since) {
        return new RollCall(
                entries.stream().filter(e -> !e.due().isBefore(since)).toList(),
                unplanned.stream().filter(at -> !at.isBefore(since)).toList());
    }

    /** まだ決まっていない予定を除いた点呼を返す。止められたワークフローは、待っても動かないため。 */
    public RollCall settled() {
        return new RollCall(entries.stream().filter(e -> e.status() != Status.WAITING).toList(), unplanned);
    }

    public long count(Status status) {
        return entries.stream().filter(e -> e.status() == status).count();
    }

    /** 動いた回数。遅れた分も含む。 */
    public long ran() {
        return entries.stream().filter(e -> e.ranAt() != null).count();
    }

    /** 遅れの中央値。一度も動いていなければ空。 */
    public Optional<Duration> medianDelay() {
        List<Duration> delays = entries.stream().flatMap(e -> e.delay().stream()).sorted().toList();
        return delays.isEmpty() ? Optional.empty() : Optional.of(delays.get((delays.size() - 1) / 2));
    }

    /**
     * 最後に動いた回より後に、動いていない予定が並んでいて、その最初のひとつが抜けと決まっていれば、並びを返す。
     * まだ遅れて動くかもしれないうちは空。
     */
    public List<Entry> silence() {
        int start = entries.size();
        while (start > 0 && entries.get(start - 1).ranAt() == null) {
            start--;
        }
        List<Entry> tail = entries.subList(start, entries.size());
        return tail.isEmpty() || tail.getFirst().status() != Status.MISSED ? List.of() : tail;
    }
}
