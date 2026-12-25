package io.github.prottayray.guardian.fixture;

import java.util.regex.Matcher;

/**
 * The JSON of a flow version with the stages <i>Create booking</i> and <i>Pay</i>, as guardian-server delivers it.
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
                    "storagePolicy": "SERVER", "ttlMs": 300000, "contextWhitelist": ["bookingId"],
                    "identifier": {"requestMatcher": "request.path == '/bookings'", "resolutionPolicy": "INITIALIZE",
                                   "lookupParams": null, "indexParams": "{'booking': [context.bookingId]}"},
                    "validator": {"delayMinMs": 0, "delayMaxMs": null, "repeatMin": 1, "repeatMax": 1,
                                  "requestValidator": null, "responseValidator": null}},
                   {"id": 2, "stageKey": "22222222-2222-2222-2222-222222222222", "serviceId": 8,
                    "serviceName": "payment-service", "name": "Pay", "type": "API",
                    "storagePolicy": null, "ttlMs": null, "contextWhitelist": null,
                    "identifier": {"requestMatcher": "request.path == '/payments'",
                                   "resolutionPolicy": "IDENTIFIER_ONLY",
                                   "lookupParams": "{'booking': [request.body.bookingId]}", "indexParams": null},
                    "validator": {"delayMinMs": 1000, "delayMaxMs": 60000, "repeatMin": 1, "repeatMax": 1,
                                  "requestValidator": "request.body.bookingId == context.bookingId",
                                  "responseValidator": "response.statusCode == 200"}}],
                 "connectors": [{"fromStageId": 1, "toStageId": 2}]}
                """.formatted(flowId, versionId));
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
