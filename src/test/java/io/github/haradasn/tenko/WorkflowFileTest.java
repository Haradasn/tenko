package io.github.haradasn.tenko;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WorkflowFileTest {

    private static List<String> read(String yaml) {
        return WorkflowFile.schedules(yaml).stream().map(Schedule::toString).toList();
    }

    @Test
    void 予定とタイムゾーンを取り出す() {
        assertEquals(List.of("17 */3 * * * (UTC)", "30 5 * * 1-5 (America/New_York)"), read("""
                name: uptime
                on:
                  schedule:
                    - cron: "17 */3 * * *"   # 3時間ごと
                    - cron: '30 5 * * 1-5'
                      timezone: "America/New_York"
                  workflow_dispatch:
                jobs: {}
                """));
    }

    @Test
    void onに引用符があっても読む() {
        assertEquals(List.of("0 0 * * * (UTC)"), read("""
                "on": { schedule: [ { cron: "0 0 * * *" } ] }
                """));
    }

    @ParameterizedTest
    @ValueSource(strings = {"on: push", "on: [push, pull_request]", "on:\n  push:\n    branches: [main]", "name: x", "", "- a"})
    void 定期実行がなければ空(String yaml) {
        assertTrue(WorkflowFile.schedules(yaml).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "on: { schedule: [ { cron: '@daily' } ] }",
        "on: { schedule: [ { cron: '0 0 * * *', timezone: 'Mars/Base' } ] }",
        "on: [unclosed",
        "on: !!java.net.URL ['http://example.com']"
    })
    void 読めないファイルは断る(String yaml) {
        assertThrows(IllegalArgumentException.class, () -> WorkflowFile.schedules(yaml));
    }
}
