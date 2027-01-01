package io.github.prottayray.guardian.core.internal.seal;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Owner;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/*
 * The names are short, because a cookie has little room. A reference is a run without a stage. It only says where the
 * run is, and when it started.
 */
final class RunCodec {

    private static final long FORMAT = 1;

    private final KeyScope scope;

    RunCodec(KeyScope scope) {
        this.scope = scope;
    }

    byte[] write(long flowId, Run run) {
        Map<String, Object> json = begin(flowId, new RunReference(run.id(), run.flowVersionId()));
        json.put(Field.STAGE, run.stageKey());
        json.put(Field.COUNT, run.stageCount());
        json.put(Field.VISIT, run.visit());
        if (run.deviated()) {
            json.put(Field.DEVIATED, true);
        }
        json.put(Field.STARTED_AT, run.startedAt().toEpochMilli());
        json.put(Field.LAST_TRANSITION_AT, run.lastTransitionAt().toEpochMilli());
        json.put(Field.EXPIRES_AT, run.expiresAt().toEpochMilli());
        if (run.clientStayEndsAt() != null) {
            json.put(Field.COOKIE_STAY_ENDS_AT, run.clientStayEndsAt().toEpochMilli());
        }
        if (run.owner() != null) {
            json.put(Field.OWNER, run.owner().fingerprint());
        }
        if (!run.context().isEmpty()) {
            json.put(Field.CONTEXT, run.context());
        }
        return JsonWriter.write(json);
    }

    byte[] writeReference(long flowId, Run run) {
        Map<String, Object> json = begin(flowId, new RunReference(run.id(), run.flowVersionId()));
        json.put(Field.STARTED_AT, run.startedAt().toEpochMilli());
        return JsonWriter.write(json);
    }

    private Map<String, Object> begin(long flowId, RunReference reference) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put(Field.FORMAT, FORMAT);
        json.put(Field.FLOW, flowId);
        json.put(Field.ENVIRONMENT, scope.environmentId());
        if (scope.audienceId() != null) {
            json.put(Field.AUDIENCE, scope.audienceId());
        }
        json.put(Field.RUN, reference.runId());
        json.put(Field.VERSION, reference.flowVersionId().toString());
        return json;
    }

    // The message of the cause names only fields, but the cause itself is of no use to anyone.
    @SuppressWarnings("PMD.PreserveStackTrace")
    FoundRun read(long flowId, byte[] content) throws UnreadableRunException {
        try {
            JsonObject json = JsonObject.read(content);
            if (json.required(Field.FORMAT, JsonType.NUMBER) != FORMAT) {
                throw new UnreadableRunException("comes from another version of the Guardian SDK");
            }
            requireSamePlace(flowId, json);
            RunReference reference = new RunReference(
                    json.required(Field.RUN, JsonType.TEXT), json.required(Field.VERSION, JsonType.ID));
            return json.optional(Field.STAGE, JsonType.TEXT).isEmpty()
                    ? FoundRun.of(reference, readTime(json, Field.STARTED_AT))
                    : FoundRun.of(readRun(reference, json));
        } catch (JsonException exception) {
            throw new UnreadableRunException("comes from another version of the Guardian SDK");
        }
    }

    private static Run readRun(RunReference reference, JsonObject json) throws JsonException {
        return new Run(
                reference.runId(),
                reference.flowVersionId(),
                json.required(Field.STAGE, JsonType.TEXT),
                json.required(Field.COUNT, JsonType.NUMBER),
                json.required(Field.VISIT, JsonType.NUMBER),
                json.optional(Field.DEVIATED, JsonType.FLAG).orElse(false),
                readTime(json, Field.STARTED_AT),
                readTime(json, Field.LAST_TRANSITION_AT),
                readTime(json, Field.EXPIRES_AT),
                json.optional(Field.COOKIE_STAY_ENDS_AT, JsonType.NUMBER)
                        .map(Instant::ofEpochMilli)
                        .orElse(null),
                json.optional(Field.OWNER, JsonType.TEXT).map(Owner::new).orElse(null),
                json.optional(Field.CONTEXT, JsonType.OBJECT)
                        .map(RunCodec::readContext)
                        .orElse(Map.of()));
    }

    private static Map<String, Object> readContext(JsonObject json) {
        Map<String, Object> context = new LinkedHashMap<>();
        json.values().forEach((key, value) -> {
            // Nobody can store null, see ContextValues.
            if (value != null) {
                context.put(key, value);
            }
        });
        return Collections.unmodifiableMap(context);
    }

    private void requireSamePlace(long flowId, JsonObject json) throws JsonException, UnreadableRunException {
        KeyScope writtenFor = new KeyScope(
                json.required(Field.ENVIRONMENT, JsonType.NUMBER),
                json.optional(Field.AUDIENCE, JsonType.TEXT).orElse(null));
        if (json.required(Field.FLOW, JsonType.NUMBER) != flowId || !writtenFor.equals(scope)) {
            throw new UnreadableRunException("belongs to another flow, environment or audience");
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
        private static final String OWNER = "o";
        private static final String CONTEXT = "c";
    }
}
