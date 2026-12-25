package io.github.prottayray.guardian.fixture;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the JSON of a flow version for tests. A stage called {@code pay} is {@code POST /pay}. Each stage follows
 * the one before it, and the first one starts a run.
 */
public final class FlowBuilder {

    private static final String DAY_MS = "86400000";

    private final long flowId;
    private final List<Map<String, String>> stages = new ArrayList<>();
    private final List<String> connectors = new ArrayList<>();
    private long versionId;
    private long publishedVersionId;
    private String mode = "ENFORCE";
    private boolean enabled = true;
    private boolean contextPropagationEnabled = true;
    private String effectiveAt = "2020-01-01T00:00:00Z";
    private String previousVersionId = "null";

    private FlowBuilder(long flowId) {
        this.flowId = flowId;
        this.versionId = flowId;
        this.publishedVersionId = flowId;
    }

    public static FlowBuilder flow(long flowId) {
        return new FlowBuilder(flowId);
    }

    public FlowBuilder version(long id, long publishedId) {
        versionId = id;
        publishedVersionId = publishedId;
        return this;
    }

    public FlowBuilder mode(String newMode) {
        mode = newMode;
        return this;
    }

    public FlowBuilder switchedOff() {
        enabled = false;
        return this;
    }

    public FlowBuilder withoutContext() {
        contextPropagationEnabled = false;
        return this;
    }

    public FlowBuilder effectiveAt(String time) {
        effectiveAt = time;
        return this;
    }

    /**
     * Adds a stage that follows the one before it.
     *
     * @param settings names and values in turns, such as {@code "ttlMs", "1000"}. Expressions are written as they are
     */
    public FlowBuilder stage(String name, String... settings) {
        if (!stages.isEmpty()) {
            connect(stages.size(), stages.size() + 1);
        }
        return separateStage(name, settings);
    }

    /** Adds a stage without a connector. */
    public FlowBuilder separateStage(String name, String... settings) {
        Map<String, String> stage = new LinkedHashMap<>();
        stage.put("name", name);
        stage.put("requestMatcher", "request.method == 'POST' && request.path == '/" + name + "'");
        stage.put("resolutionPolicy", stages.isEmpty() ? "INITIALIZE" : "COOKIE_ONLY");
        for (int i = 0; i < settings.length; i += 2) {
            stage.put(settings[i], settings[i + 1]);
        }
        stages.add(stage);
        return this;
    }

    /** Connects two stages by their numbers, starting at 1. */
    public FlowBuilder connect(int from, int to) {
        connectors.add("{\"fromStageId\": " + from + ", \"toStageId\": " + to + "}");
        return this;
    }

    public SampleFlow build() {
        List<String> stagesJson = new ArrayList<>();
        for (int i = 0; i < stages.size(); i++) {
            stagesJson.add(stageJson(i + 1, stages.get(i)));
        }
        return new SampleFlow("""
                {"flowVersionId": %d, "version": %d,
                 "flow": {"id": %d, "name": "Flow %d", "enabled": %b, "enforcementMode": "%s",
                          "publishedVersionId": %d, "effectiveAt": "%s", "previousVersionId": %s},
                 "contextPropagationEnabled": %b, "stages": [%s], "connectors": [%s]}
                """.formatted(
                        versionId,
                        versionId,
                        flowId,
                        flowId,
                        enabled,
                        mode,
                        publishedVersionId,
                        effectiveAt,
                        previousVersionId,
                        contextPropagationEnabled,
                        String.join(",", stagesJson),
                        String.join(",", connectors)));
    }

    private String stageJson(int id, Map<String, String> stage) {
        boolean isLast = connectors.stream().noneMatch(connector -> connector.contains("\"fromStageId\": " + id + ","));
        return """
                {"id": %d, "stageKey": "%d", "serviceId": 7, "serviceName": "%s", "name": "%s", "type": "API",
                 "storagePolicy": %s, "ttlMs": %s, "contextWhitelist": %s,
                 "identifier": {"requestMatcher": %s, "resolutionPolicy": "%s", "lookupParams": null,
                                "indexParams": null},
                 "validator": {"delayMinMs": %s, "delayMaxMs": %s, "repeatMin": %s, "repeatMax": %s,
                               "requestValidator": %s, "responseValidator": %s}}
                """.formatted(
                        id,
                        id,
                        stage.getOrDefault("serviceName", FakeGuardianServer.SERVICE_NAME),
                        stage.get("name"),
                        isLast ? "null" : quote(stage.getOrDefault("storagePolicy", "CLIENT")),
                        isLast ? "null" : stage.getOrDefault("ttlMs", DAY_MS),
                        stage.getOrDefault("contextWhitelist", "null"),
                        quote(stage.get("requestMatcher")),
                        stage.get("resolutionPolicy"),
                        stage.getOrDefault("delayMinMs", "0"),
                        stage.getOrDefault("delayMaxMs", "null"),
                        stage.getOrDefault("repeatMin", "1"),
                        stage.getOrDefault("repeatMax", "1"),
                        quote(stage.get("requestValidator")),
                        quote(stage.get("responseValidator")));
    }

    private static String quote(String text) {
        return text == null ? "null" : '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /** All versions as a JSON list. */
    public static String toJson(List<SampleFlow> flows) {
        return flows.stream().map(SampleFlow::json).collect(Collectors.joining(",", "[", "]"));
    }
}
