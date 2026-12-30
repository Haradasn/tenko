package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CronExpressionTest {

    /** 2026年11月1日は日曜日。 */
    private static final LocalDate SUNDAY = LocalDate.of(2026, 11, 1);

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            17 */3 * * *     | 00:17 03:17 06:17 09:17 12:17 15:17 18:17 21:17
            15 4,5 * * *     | 04:15 05:15
            30 4-6 * * *     | 04:30 05:30 06:30
            20/15 0 * * *    | 00:20 00:35 00:50
            10-30/10 23 * * *| 23:10 23:20 23:30
            0 0 * * SUN      | 00:00
            0 0 1 nov *      | 00:00
            """)
    void 一日の予定時刻を並べる(String cron, String expected) {
        List<String> times = CronExpression.parse(cron).timesOn(SUNDAY).stream()
                .map(time -> time.toLocalTime().toString())
                .toList();
        assertEquals(List.of(expected.split(" ")), times);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            0 0 * * 1-5   | 2 3 4 5 6 9 10 11 12 13 16 17 18 19 20 23 24 25 26 27 30
            0 0 * * 0     | 1 8 15 22 29
            0 0 13 * *    | 13
            0 0 13 * FRI  | 6 13 20 27
            0 0 3 * MON   | 2 3 9 16 23 30
            0 0 */10 * *  | 1 11 21
            0 0 31 * *    | ''
            0 0 * 12 *    | ''
            """)
    void 動く日を選ぶ(String cron, String expected) {
        CronExpression expression = CronExpression.parse(cron);
        String days = String.join(" ", IntStream.rangeClosed(1, 30)
                .filter(day -> !expression.timesOn(SUNDAY.withDayOfMonth(day)).isEmpty())
                .mapToObj(String::valueOf)
                .toList());
        assertEquals(expected, days);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "* * * *", "* * * * * *", "@daily", "60 * * * *", "* 24 * * *", "* * 0 * *", "* * * 13 *", "* * * * 7",
        "*/0 * * * *", "5-1 * * * *", "a * * * *", "1,,2 * * * *", "1-2-3 * * * *", "1/2/3 * * * *", "-5 * * * *",
        "* * * MON *", "* * L * *", "99999999999 * * * *"
    })
    void GitHubが受け付けない式は断る(String cron) {
        assertThrows(IllegalArgumentException.class, () -> CronExpression.parse(cron));
    }

    @Test
    void 余分な空白はそろえる() {
        assertEquals("0 1 * * 1", CronExpression.parse("  0  1 * *\t1 ").toString());
    }
}
