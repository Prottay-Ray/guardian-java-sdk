package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * JSON as a short text. Versions are kept like this to save them, because their JSON needs about ten times as much
 * memory.
 */
final class PackedJson {

    private PackedJson() {}

    static String pack(JsonObject json) {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream output = new GZIPOutputStream(packed)) {
            output.write(JsonWriter.write(json.values()));
        } catch (IOException exception) {
            throw new UncheckedIOException("Writing to memory failed", exception);
        }
        return Base64.getEncoder().encodeToString(packed.toByteArray());
    }

    static JsonObject unpack(String packed) throws JsonException, IOException {
        try (GZIPInputStream input =
                new GZIPInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(packed)))) {
            return JsonObject.read(input.readAllBytes());
        }
    }
}
