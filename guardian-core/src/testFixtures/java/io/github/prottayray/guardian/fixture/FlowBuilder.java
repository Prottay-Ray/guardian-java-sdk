package io.github.prottayray.guardian.fixture;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private Long publishedVersionId;
    private Long nextVersionId;
    private String mode = "ENFORCE";
    private boolean enabled = true;
    private boolean contextPropagationEnabled = true;
    private long projectId = 1;
    private boolean sharesRequests;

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

    /** Another version waits until all instances have it. */
    public FlowBuilder waiting(long nextId) {
        nextVersionId = nextId;
        return this;
    }

    /** The first version of the flow waits, so the flow does not run yet. */
    public FlowBuilder notStarted() {
        nextVersionId = versionId;
        publishedVersionId = null;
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

    public FlowBuilder project(long id) {
        projectId = id;
        return this;
    }

    /** Lets another flow of the project allow requests that have no run of this one. */
    public FlowBuilder sharingRequests() {
        sharesRequests = true;
        return this;
    }

    public FlowBuilder withoutContext() {
        contextPropagationEnabled = false;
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
        connectors.add("{\"fromStageKey\": \"" + from + "\", \"toStageKey\": \"" + to + "\"}");
        return this;
    }

    public SampleFlow build() {
        List<String> stagesJson = new ArrayList<>();
        for (int i = 0; i < stages.size(); i++) {
            stagesJson.add(stageJson(i + 1, asDelivered(stages.get(i))));
        }
        return new SampleFlow("""
                {"flowVersionId": "%s", "version": %d, "requires": [],
                 "flow": {"id": %d, "projectId": %d, "name": "Flow %d", "enabled": %b, "enforcementMode": "%s",
                          "publishedVersionId": %s, "nextVersionId": %s, "previousVersionId": null},
                 "contextPropagationEnabled": %b, "sharesRequests": %b, "stages": [%s], "connectors": [%s]}
                """.formatted(
                        SampleFlow.id(versionId),
                        versionId,
                        flowId,
                        projectId,
                        flowId,
                        enabled,
                        mode,
                        idOf(publishedVersionId),
                        idOf(nextVersionId),
                        contextPropagationEnabled,
                        sharesRequests,
                        String.join(",", stagesJson),
                        String.join(",", connectors)));
    }

    private static String idOf(Long version) {
        return version == null ? "null" : '"' + SampleFlow.id(version).toString() + '"';
    }

    // Expressions that only the service of a stage evaluates are not delivered to other services.
    private static Map<String, String> asDelivered(Map<String, String> stage) {
        Map<String, String> delivered = new LinkedHashMap<>(stage);
        if (!stage.getOrDefault("serviceName", FakeGuardianServer.SERVICE_NAME)
                .equals(FakeGuardianServer.SERVICE_NAME)) {
            List.of("requestMatcher", "lookupParams", "requestValidator", "responseValidator")
                    .forEach(delivered::remove);
        }
        return delivered;
    }

    private String stageJson(int id, Map<String, String> stage) {
        boolean isLast =
                connectors.stream().noneMatch(connector -> connector.contains("\"fromStageKey\": \"" + id + "\","));
        return """
                {"stageKey": "%d", "serviceName": "%s", "name": "%s",
                 "storagePolicy": %s, "ttlMs": %s, "contextWhitelist": %s,
                 "identifier": {"requestMatcher": %s, "resolutionPolicy": "%s", "lookupParams": %s,
                                "indexParams": %s},
                 "validator": {"delayMinMs": %s, "delayMaxMs": %s, "repeatMin": %s, "repeatMax": %s,
                               "requestValidator": %s, "responseValidator": %s}}
                """.formatted(
                        id,
                        stage.getOrDefault("serviceName", FakeGuardianServer.SERVICE_NAME),
                        stage.get("name"),
                        storagePolicy(stage, isLast),
                        isLast ? "null" : stage.getOrDefault("ttlMs", DAY_MS),
                        stage.getOrDefault("contextWhitelist", "null"),
                        quote(stage.get("requestMatcher")),
                        stage.get("resolutionPolicy"),
                        quote(stage.get("lookupParams")),
                        quote(stage.get("indexParams")),
                        stage.getOrDefault("delayMinMs", "0"),
                        stage.getOrDefault("delayMaxMs", "null"),
                        stage.getOrDefault("repeatMin", "1"),
                        stage.getOrDefault("repeatMax", "1"),
                        quote(stage.get("requestValidator")),
                        quote(stage.get("responseValidator")));
    }

    /** A last stage only has one when it is {@code SERVER}. */
    private static String storagePolicy(Map<String, String> stage, boolean isLast) {
        String policy = stage.getOrDefault("storagePolicy", "CLIENT");
        return isLast && !"SERVER".equals(policy) ? "null" : quote(policy);
    }

    private static String quote(String text) {
        return text == null ? "null" : '"' + text.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }
}
