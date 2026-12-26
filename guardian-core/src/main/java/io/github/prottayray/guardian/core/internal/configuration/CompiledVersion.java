package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The result of compiling one delivered version.
 *
 * @param version null when it cannot be used
 * @param problem null when it can be used
 * @param recognized which requests are its stages, null when it can be used
 * @param packed the JSON as {@link PackedJson}, to save it
 */
record CompiledVersion(
        UUID id,
        long number,
        @Nullable FlowVersion version,
        @Nullable VersionProblem problem,
        StageRecognizer.@Nullable Result recognized,
        String packed) {

    static CompiledVersion compile(JsonObject json, FlowVersionReader reader) throws JsonException {
        UUID id = json.required("flowVersionId", JsonType.ID);
        long number = json.required("version", JsonType.NUMBER);
        String packed = PackedJson.pack(json);
        try {
            return new CompiledVersion(id, number, reader.read(json), null, null, packed);
        } catch (UnusableVersionException exception) {
            return new CompiledVersion(id, number, null, exception.problem(), reader.recognize(json), packed);
        }
    }
}
