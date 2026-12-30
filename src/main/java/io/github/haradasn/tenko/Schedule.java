package io.github.haradasn.tenko;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.util.List;
import java.util.TreeSet;

/** ワークフローに書かれた予定ひとつ（cron 式とタイムゾーン）。 */
public record Schedule(CronExpression cron, ZoneId zone) {

    /** {@code from} 以上 {@code to} 未満の予定時刻を、早い順に返す。 */
    public List<Instant> between(Instant from, Instant to) {
        TreeSet<Instant> times = new TreeSet<>();
        // 夏時間で時刻が日付をまたいで進むこともあるので、前日から見る
        LocalDate last = to.atZone(zone).toLocalDate();
        for (LocalDate day = from.atZone(zone).toLocalDate().minusDays(1); !day.isAfter(last); day = day.plusDays(1)) {
            for (LocalDateTime local : cron.timesOn(day)) {
                Instant time = toInstant(local);
                if (!time.isBefore(from) && time.isBefore(to)) {
                    times.add(time);
                }
            }
        }
        return List.copyOf(times);
    }

    private Instant toInstant(LocalDateTime local) {
        ZoneOffsetTransition transition = zone.getRules().getTransition(local);
        if (transition != null && transition.isGap()) {
            // 夏時間の始まりで存在しない時刻は、次に存在する時刻へ進む（2:30 → 3:00）
            return transition.getInstant();
        }
        // 夏時間の終わりで2回ある時刻は、1回目だけを数える
        return local.atZone(zone).toInstant();
    }

    @Override
    public String toString() {
        return zone.getId().equals("UTC") ? cron + " (UTC)" : "%s (%s)".formatted(cron, zone);
    }
}
