package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FormatTest {

    @ParameterizedTest
    @CsvSource({"PT59S, 0分", "PT59M, 59分", "PT1H, 1時間", "PT25H55M, 25時間55分", "PT48H, 2日", "P7DT6H20M, 7日6時間"})
    void 長さ(Duration duration, String expected) {
        assertEquals(expected, Format.duration(duration));
    }

    @Test
    void 時刻() {
        assertEquals("12/30(水) 09:17", Format.time(Instant.parse("2026-12-30T00:17:00Z"), ZoneId.of("Asia/Tokyo")));
    }

    @Test
    void 全角は二桁に数える() {
        assertEquals(8, Format.width("抜け 1回"));
        assertEquals("  抜け", Format.right("抜け", 6));
        assertEquals("ab  ", Format.left("ab", 4));
    }
}
