package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import org.jspecify.annotations.Nullable;

/**
 * The result of compiling one delivered version.
 *
 * @param version null when it cannot be used
 * @param problem null when it can be used
 * @param packed the JSON as {@link PackedJson}, to save it
 */
record CompiledVersion(
        long id,
        long number,
        @Nullable FlowVersion version,
        @Nullable String problem,
        String packed) {

    static CompiledVersion compile(JsonObject json, FlowVersionReader reader) throws JsonException {
        long id = json.required("flowVersionId", JsonType.NUMBER);
        long number = json.required("version", JsonType.NUMBER);
        String packed = PackedJson.pack(json);
        try {
            return new CompiledVersion(id, number, reader.read(json), null, packed);
        } catch (UnusableVersionException exception) {
            return new CompiledVersion(id, number, null, exception.getMessage(), packed);
        }
    }
}
