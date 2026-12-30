package io.github.haradasn.tenko;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/** ワークフローのファイルから、定期実行の予定を取り出す。 */
public final class WorkflowFile {

    private static final ZoneId UTC = ZoneId.of("UTC");

    private WorkflowFile() {}

    /**
     * @return 予定の一覧。定期実行のないワークフローなら空
     * @throws IllegalArgumentException YAML か cron 式を読めないとき
     */
    public static List<Schedule> schedules(String yaml) {
        Object root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
        } catch (YAMLException e) {
            throw new IllegalArgumentException("YAML を読めません", e);
        }
        if (!(root instanceof Map<?, ?> workflow)) {
            return List.of();
        }
        // YAML 1.1 では、引用符のない on が真偽値の true として読まれる
        Object on = workflow.containsKey("on") ? workflow.get("on") : workflow.get(Boolean.TRUE);
        if (!(on instanceof Map<?, ?> events) || !(events.get("schedule") instanceof List<?> entries)) {
            return List.of();
        }
        List<Schedule> schedules = new ArrayList<>();
        for (Object entry : entries) {
            if (entry instanceof Map<?, ?> schedule && schedule.get("cron") != null) {
                CronExpression cron = CronExpression.parse(schedule.get("cron").toString());
                schedules.add(new Schedule(cron, zone(schedule.get("timezone"))));
            }
        }
        return List.copyOf(schedules);
    }

    private static ZoneId zone(Object timezone) {
        if (timezone == null) {
            return UTC;
        }
        try {
            return ZoneId.of(timezone.toString());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("タイムゾーンを読めません: \"%s\"".formatted(timezone), e);
        }
    }
}
