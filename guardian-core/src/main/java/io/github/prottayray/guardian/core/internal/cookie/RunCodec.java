package io.github.prottayray.guardian.core.internal.cookie;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.Run;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Writes a run as JSON and reads it again. The names are short, because a cookie has little room. */
final class RunCodec {

    private static final long FORMAT = 1;

    private final KeyScope scope;

    RunCodec(KeyScope scope) {
        this.scope = scope;
    }

    byte[] write(long flowId, Run run) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put(Field.FORMAT, FORMAT);
        json.put(Field.FLOW, flowId);
        json.put(Field.ENVIRONMENT, scope.environmentId());
        if (scope.audienceId() != null) {
            json.put(Field.AUDIENCE, scope.audienceId());
        }
        json.put(Field.RUN, run.id());
        json.put(Field.VERSION, run.flowVersionId());
        json.put(Field.STAGE, run.stageId());
        json.put(Field.COUNT, run.stageCount());
        json.put(Field.VISIT, run.visit());
        if (run.deviated()) {
            json.put(Field.DEVIATED, true);
        }
        json.put(Field.STARTED_AT, run.startedAt().toEpochMilli());
        json.put(Field.LAST_TRANSITION_AT, run.lastTransitionAt().toEpochMilli());
        json.put(Field.EXPIRES_AT, run.expiresAt().toEpochMilli());
        json.put(Field.COOKIE_STAY_ENDS_AT, run.cookieStayEndsAt().toEpochMilli());
        if (!run.context().isEmpty()) {
            json.put(Field.CONTEXT, run.context());
        }
        return JsonWriter.write(json);
    }

    // The message of the cause names only fields, but the cause itself is of no use to anyone.
    @SuppressWarnings("PMD.PreserveStackTrace")
    Run read(long flowId, byte[] content) throws UnreadableCookieException {
        try {
            JsonObject json = JsonObject.read(content);
            if (json.required(Field.FORMAT, JsonType.NUMBER) != FORMAT) {
                throw new UnreadableCookieException("comes from another version of the Guardian SDK");
            }
            requireSamePlace(flowId, json);
            return new Run(
                    json.required(Field.RUN, JsonType.TEXT),
                    json.required(Field.VERSION, JsonType.NUMBER),
                    json.required(Field.STAGE, JsonType.NUMBER),
                    json.required(Field.COUNT, JsonType.NUMBER),
                    json.required(Field.VISIT, JsonType.NUMBER),
                    json.optional(Field.DEVIATED, JsonType.FLAG).orElse(false),
                    readTime(json, Field.STARTED_AT),
                    readTime(json, Field.LAST_TRANSITION_AT),
                    readTime(json, Field.EXPIRES_AT),
                    readTime(json, Field.COOKIE_STAY_ENDS_AT),
                    json.optional(Field.CONTEXT, JsonType.OBJECT)
                            .map(JsonObject::values)
                            .orElse(Map.of()));
        } catch (JsonException exception) {
            throw new UnreadableCookieException("comes from another version of the Guardian SDK");
        }
    }

    private void requireSamePlace(long flowId, JsonObject json) throws JsonException, UnreadableCookieException {
        KeyScope writtenFor = new KeyScope(
                json.required(Field.ENVIRONMENT, JsonType.NUMBER),
                json.optional(Field.AUDIENCE, JsonType.TEXT).orElse(null));
        if (json.required(Field.FLOW, JsonType.NUMBER) != flowId || !writtenFor.equals(scope)) {
            throw new UnreadableCookieException("belongs to another flow, environment or audience");
        }
    }

    private static Instant readTime(JsonObject json, String name) throws JsonException {
        return Instant.ofEpochMilli(json.required(name, JsonType.NUMBER));
    }

    private static final class Field {

        private static final String FORMAT = "f";
        private static final String FLOW = "w";
        private static final String ENVIRONMENT = "e";
        private static final String AUDIENCE = "a";
        private static final String RUN = "r";
        private static final String VERSION = "v";
        private static final String STAGE = "s";
        private static final String COUNT = "n";
        private static final String VISIT = "i";
        private static final String DEVIATED = "d";
        private static final String STARTED_AT = "b";
        private static final String LAST_TRANSITION_AT = "t";
        private static final String EXPIRES_AT = "x";
        private static final String COOKIE_STAY_ENDS_AT = "z";
        private static final String CONTEXT = "c";
    }
}
