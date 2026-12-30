package io.github.haradasn.tenko;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.haradasn.tenko.RollCall.Status;
import java.time.Duration;
import java.util.List;

/** 調べた結果を、ほかのプログラムから使える JSON にする。時刻は UTC、長さは秒。 */
final class JsonReport {

    private final ObjectMapper json = new ObjectMapper();

    String render(List<Report> reports) {
        ArrayNode root = json.createArrayNode();
        reports.forEach(report -> root.add(node(report)));
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode node(Report report) {
        ObjectNode node = json.createObjectNode()
                .put("repository", report.repository().toString())
                .put("since", report.since().toString())
                .put("until", report.until().toString());
        ArrayNode workflows = node.putArray("workflows");
        for (Report.Result result : report.results()) {
            ObjectNode workflow = workflows.addObject()
                    .put("path", result.workflow().path())
                    .put("state", result.workflow().state());
            switch (result) {
                case Report.Checked checked -> fill(workflow, checked);
                case Report.Unreadable unreadable -> workflow.put("error", unreadable.reason());
            }
        }
        return node;
    }

    private static void fill(ObjectNode node, Report.Checked checked) {
        RollCall rollCall = checked.rollCall();
        ArrayNode schedules = node.putArray("schedules");
        checked.schedules().forEach(schedule -> schedules.addObject()
                .put("cron", schedule.cron().toString())
                .put("timezone", schedule.zone().getId()));
        node.put("expected", rollCall.entries().size())
                .put("ran", rollCall.ran())
                .put("late", rollCall.count(Status.LATE))
                .put("missed", rollCall.count(Status.MISSED))
                .put("waiting", rollCall.count(Status.WAITING))
                .put("unplanned", rollCall.unplanned().size())
                .put("medianDelaySeconds", rollCall.medianDelay().map(Duration::toSeconds).orElse(null))
                .put("longestGapSeconds", checked.longestGap().toSeconds());
        ArrayNode missed = node.putArray("missedAt");
        rollCall.entries().stream()
                .filter(entry -> entry.status() == Status.MISSED)
                .forEach(entry -> missed.add(entry.due().toString()));
    }
}
