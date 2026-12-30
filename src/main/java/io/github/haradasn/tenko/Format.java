package io.github.haradasn.tenko;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** 画面と通知に出す文字の形。 */
final class Format {

    private Format() {}

    static String time(Instant time, ZoneId zone) {
        return DateTimeFormatter.ofPattern("M/d(E) HH:mm", Locale.JAPAN).format(time.atZone(zone));
    }

    static String duration(Duration duration) {
        long minutes = duration.toMinutes();
        if (minutes < 60) {
            return minutes + "分";
        }
        if (minutes < 48 * 60) {
            return minutes % 60 == 0 ? minutes / 60 + "時間" : "%d時間%d分".formatted(minutes / 60, minutes % 60);
        }
        long hours = duration.toHours();
        return hours % 24 == 0 ? hours / 24 + "日" : "%d日%d時間".formatted(hours / 24, hours % 24);
    }

    /** 全角を2桁として数えた幅。 */
    static int width(String text) {
        return text.codePoints().map(c -> c >= 0x1100 && !(c >= 0x2010 && c <= 0x2E7F) ? 2 : 1).sum();
    }

    static String left(String text, int width) {
        return text + " ".repeat(Math.max(0, width - width(text)));
    }

    static String right(String text, int width) {
        return " ".repeat(Math.max(0, width - width(text))) + text;
    }
}
