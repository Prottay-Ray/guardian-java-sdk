package io.github.prottayray.guardian.fixture;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The JSON of a flow version with the stages <i>Create booking</i> and <i>Pay</i>. It contains the setting of its flow,
 * and {@link FakeGuardianServer} delivers both separately, as guardian-server does.
 */
public record SampleFlow(String json) {

    /** A version that is published and enforced. */
    public static SampleFlow of(long flowId, long versionId) {
        return new SampleFlow("""
                {"flowVersionId": %2$d, "version": %2$d,
                 "flow": {"id": %1$d, "name": "Flow %1$d", "enabled": true, "enforcementMode": "ENFORCE",
                          "publishedVersionId": %2$d, "effectiveAt": "2026-12-25T00:00:00Z", "previousVersionId": null},
                 "contextPropagationEnabled": true,
                 "stages": [
                   {"id": 1, "stageKey": "11111111-1111-1111-1111-111111111111", "serviceId": 7,
                    "serviceName": "booking-service", "name": "Create booking", "type": "API",
                    "storagePolicy": "CLIENT", "ttlMs": 300000, "contextWhitelist": ["bookingId"],
                    "identifier": {"requestMatcher": "request.path == '/bookings'", "resolutionPolicy": "INITIALIZE",
                                   "lookupParams": null, "indexParams": null},
                    "validator": {"delayMinMs": 0, "delayMaxMs": null, "repeatMin": 1, "repeatMax": 1,
                                  "requestValidator": null, "responseValidator": null}},
                   {"id": 2, "stageKey": "22222222-2222-2222-2222-222222222222", "serviceId": 8,
                    "serviceName": "payment-service", "name": "Pay", "type": "API",
                    "storagePolicy": null, "ttlMs": null, "contextWhitelist": null,
                    "identifier": {"requestMatcher": "request.path == '/payments'",
                                   "resolutionPolicy": "COOKIE_ONLY", "lookupParams": null, "indexParams": null},
                    "validator": {"delayMinMs": 1000, "delayMaxMs": 60000, "repeatMin": 1, "repeatMax": 1,
                                  "requestValidator": "request.body.bookingId == context.bookingId",
                                  "responseValidator": "response.statusCode == 200"}}],
                 "connectors": [{"fromStageId": 1, "toStageId": 2}]}
                """.formatted(flowId, versionId));
    }

    /** The settings of all flows in these versions. The first version of a flow has its setting. */
    public static List<String> settings(List<SampleFlow> versions) {
        Map<String, List<SampleFlow>> flows = versions.stream()
                .collect(Collectors.groupingBy(SampleFlow::flowId, LinkedHashMap::new, Collectors.toList()));
        return flows.values().stream()
                .map(flow -> flow.get(0)
                        .setting(flow.stream().map(SampleFlow::versionId).toList()))
                .toList();
    }

    private String setting(List<String> versionIds) {
        return "{" + find("\"flow\": \\{([^}]*)}") + ", \"versionIds\": [" + String.join(", ", versionIds) + "]}";
    }

    /** The version without the setting of its flow. */
    public String version() {
        return json.replaceFirst("\"flow\": \\{[^}]*}", "\"flowId\": " + flowId());
    }

    public String versionId() {
        return find("\"flowVersionId\": (\\d+)");
    }

    private String flowId() {
        return find("\"flow\": \\{\"id\": (\\d+)");
    }

    private String find(String pattern) {
        Matcher matcher = Pattern.compile(pattern).matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("There is no " + pattern);
        }
        return matcher.group(1);
    }

    /** Replaces the first value with this name, such as {@code with("enabled", "false")}. */
    public SampleFlow with(String name, String value) {
        String changed =
                json.replaceFirst("\"" + name + "\": [^,}]+", Matcher.quoteReplacement("\"" + name + "\": " + value));
        if (changed.equals(json)) {
            throw new IllegalArgumentException("Nothing changed for " + name);
        }
        return new SampleFlow(changed);
    }
}
