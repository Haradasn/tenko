package io.github.haradasn.tenko;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;

/**
 * GitHub Actions が受け付ける、5項目の cron 式。
 *
 * <p>GitHub のドキュメントにある範囲（{@code * , - /} と、月と曜日の英語3文字）だけを受け付ける。
 * {@code @daily} や曜日の 7 は、GitHub が対象外としているのでエラーにする。
 */
public final class CronExpression {

    private static final List<String> MONTHS =
            List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC");
    private static final List<String> DAYS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT");

    private final String source;
    private final BitSet minutes;
    private final BitSet hours;
    private final BitSet daysOfMonth;
    private final BitSet months;
    private final BitSet daysOfWeek;
    private final boolean anyDayOfMonth;
    private final boolean anyDayOfWeek;

    private CronExpression(String source, String[] fields) {
        this.source = source;
        this.minutes = parse(fields[0], "分", 0, 59, List.of());
        this.hours = parse(fields[1], "時", 0, 23, List.of());
        this.daysOfMonth = parse(fields[2], "日", 1, 31, List.of());
        this.months = parse(fields[3], "月", 1, 12, MONTHS);
        this.daysOfWeek = parse(fields[4], "曜日", 0, 6, DAYS);
        this.anyDayOfMonth = fields[2].startsWith("*");
        this.anyDayOfWeek = fields[4].startsWith("*");
    }

    /**
     * @throws IllegalArgumentException GitHub Actions の cron 式として読めないとき
     */
    public static CronExpression parse(String text) {
        String trimmed = text.strip();
        if (trimmed.startsWith("@")) {
            throw new IllegalArgumentException("GitHub Actions は %s の書き方に対応していません".formatted(trimmed));
        }
        String[] fields = trimmed.split("\\s+");
        if (fields.length != 5) {
            throw new IllegalArgumentException("cron 式は5項目で書きます: \"%s\"".formatted(trimmed));
        }
        return new CronExpression(String.join(" ", fields), fields);
    }

    /** その日に予定されている時刻を、早い順に返す。 */
    List<LocalDateTime> timesOn(LocalDate date) {
        if (!matches(date)) {
            return List.of();
        }
        List<LocalDateTime> times = new ArrayList<>(hours.cardinality() * minutes.cardinality());
        for (int h = hours.nextSetBit(0); h >= 0; h = hours.nextSetBit(h + 1)) {
            for (int m = minutes.nextSetBit(0); m >= 0; m = minutes.nextSetBit(m + 1)) {
                times.add(date.atTime(h, m));
            }
        }
        return times;
    }

    private boolean matches(LocalDate date) {
        if (!months.get(date.getMonthValue())) {
            return false;
        }
        boolean dayOfMonth = daysOfMonth.get(date.getDayOfMonth());
        boolean dayOfWeek = daysOfWeek.get(date.getDayOfWeek().getValue() % 7);
        // POSIX: 日と曜日の両方を絞ったときは「どちらかに当てはまる日」になる
        return anyDayOfMonth || anyDayOfWeek ? dayOfMonth && dayOfWeek : dayOfMonth || dayOfWeek;
    }

    private static BitSet parse(String field, String label, int min, int max, List<String> names) {
        BitSet values = new BitSet(max + 1);
        for (String part : field.split(",", -1)) {
            String[] rangeAndStep = part.split("/", -1);
            if (rangeAndStep.length > 2) {
                throw invalid(label, field);
            }
            String range = rangeAndStep[0];
            boolean hasStep = rangeAndStep.length == 2;
            int step = hasStep ? number(rangeAndStep[1], label, field) : 1;
            int from;
            int to;
            if (range.equals("*")) {
                from = min;
                to = max;
            } else {
                String[] ends = range.split("-", -1);
                if (ends.length > 2) {
                    throw invalid(label, field);
                }
                from = value(ends[0], label, field, min, names);
                // "20/15" は「20から最後まで15おき」
                to = ends.length == 2 ? value(ends[1], label, field, min, names) : hasStep ? max : from;
            }
            if (step < 1 || from < min || to > max || from > to) {
                throw new IllegalArgumentException("%sは %d〜%d で書きます: \"%s\"".formatted(label, min, max, field));
            }
            for (int v = from; v <= to; v += step) {
                values.set(v);
            }
        }
        return values;
    }

    private static int value(String text, String label, String field, int min, List<String> names) {
        int name = names.indexOf(text.toUpperCase(Locale.ROOT));
        return name >= 0 ? name + min : number(text, label, field);
    }

    private static int number(String text, String label, String field) {
        if (!text.matches("[0-9]{1,4}")) {
            throw invalid(label, field);
        }
        return Integer.parseInt(text);
    }

    private static IllegalArgumentException invalid(String label, String field) {
        return new IllegalArgumentException("%sの書き方を読めません: \"%s\"".formatted(label, field));
    }

    @Override
    public String toString() {
        return source;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CronExpression that && source.equals(that.source);
    }

    @Override
    public int hashCode() {
        return source.hashCode();
    }
}
