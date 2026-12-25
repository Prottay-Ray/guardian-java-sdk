package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * Saves the configuration in a file. The first line has a signature, so that nobody without the key can change what
 * is enforced. The rest is JSON.
 */
public final class ConfigurationFile implements ConfigurationStore {

    private static final String FORMAT = "guardian-configuration-1";
    private static final String ALGORITHM = "HmacSHA256";
    private static final int HEADER_PARTS = 4;

    private final Path path;
    private final KeyRing keyRing;
    private final String serviceName;
    private final @Nullable String audienceId;

    /**
     * Creates the store.
     *
     * @param audienceId the audience in the properties of this application, or null
     */
    public ConfigurationFile(Path path, KeyRing keyRing, String serviceName, @Nullable String audienceId) {
        this.path = path.toAbsolutePath();
        this.keyRing = keyRing;
        this.serviceName = serviceName;
        this.audienceId = audienceId;
    }

    @Override
    public void save(ConfigurationDocument document, Instant now) throws IOException {
        try {
            String environmentId =
                    document.environment().required("id", JsonType.NUMBER).toString();
            byte[] content = toJson(document, now);
            String signature = sign(content, environmentId, keyRing.activeId());
            String header = String.join(" ", FORMAT, environmentId, keyRing.activeId(), signature) + "\n";
            ByteArrayOutputStream file = new ByteArrayOutputStream();
            file.writeBytes(header.getBytes(StandardCharsets.UTF_8));
            file.writeBytes(content);
            replaceFile(file.toByteArray());
        } catch (JsonException exception) {
            throw new IOException("The configuration has no environment", exception);
        }
    }

    // Written next to the file and then renamed, so that a crash never leaves half of it.
    private void replaceFile(byte[] content) throws IOException {
        Path directory = Files.createDirectories(path.getParent());
        Path newFile = Files.createTempFile(directory, "guardian", ".tmp");
        try {
            Files.write(newFile, content);
            Files.move(newFile, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(newFile);
        }
    }

    private byte[] toJson(ConfigurationDocument document, Instant now) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put(Field.SERVICE, serviceName);
        json.put(Field.SAVED_AT, now.toString());
        json.put(Field.CLOCK_DIFFERENCE, document.clockDifference().toMillis());
        json.put(Field.SNAPSHOT, document.snapshotId());
        json.put(Field.ENVIRONMENT, document.environment().values());
        json.put(Field.AUDIENCE, document.audienceId());
        json.put(
                Field.FLOW_VERSIONS,
                document.flowVersions().stream().map(JsonObject::values).toList());
        return JsonWriter.write(json);
    }

    @Override
    public Optional<Saved> load() throws IOException {
        if (!Files.exists(path)) {
            return Optional.empty();
        }
        byte[] file = Files.readAllBytes(path);
        int endOfHeader = indexOfLineEnd(file);
        String[] header = new String(file, 0, endOfHeader, StandardCharsets.UTF_8).split(" ", -1);
        byte[] content = Arrays.copyOfRange(file, Math.min(endOfHeader + 1, file.length), file.length);
        if (header.length != HEADER_PARTS || !FORMAT.equals(header[0])) {
            throw new IOException("It was not written by this version of Guardian");
        }
        String expected = sign(content, header[1], header[2]);
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), header[HEADER_PARTS - 1].getBytes(StandardCharsets.UTF_8))) {
            throw new IOException("It was changed, or written with another key or for another audience");
        }
        try {
            return Optional.of(read(JsonObject.read(content)));
        } catch (JsonException exception) {
            throw new IOException("It was not written by this version of Guardian", exception);
        }
    }

    private static int indexOfLineEnd(byte[] file) {
        int index = 0;
        while (index < file.length && file[index] != '\n') {
            index++;
        }
        return index;
    }

    private Saved read(JsonObject json) throws JsonException, IOException {
        if (!serviceName.equals(json.required(Field.SERVICE, JsonType.TEXT))) {
            throw new IOException("It belongs to another service");
        }
        ConfigurationDocument document = new ConfigurationDocument(
                json.required(Field.SNAPSHOT, JsonType.TEXT),
                json.required(Field.ENVIRONMENT, JsonType.OBJECT),
                json.optional(Field.AUDIENCE, JsonType.TEXT).orElse(null),
                json.required(Field.FLOW_VERSIONS, JsonType.listOf(JsonType.OBJECT)),
                Duration.ofMillis(json.required(Field.CLOCK_DIFFERENCE, JsonType.NUMBER)));
        return new Saved(document, json.required(Field.SAVED_AT, JsonType.TIME));
    }

    private String sign(byte[] content, String environmentId, String keyId) throws IOException {
        try {
            KeyScope scope = new KeyScope(Long.parseLong(environmentId), audienceId);
            byte[] key = keyRing.deriveAll(KeyPurpose.CONFIGURATION, scope).get(keyId);
            if (key == null) {
                throw new IOException("It was written with the key \"" + keyId + "\", which is not configured");
            }
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(content));
        } catch (NumberFormatException exception) {
            throw new IOException("It was not written by this version of Guardian", exception);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Every Java runtime supports " + ALGORITHM, exception);
        }
    }

    @Override
    public String toString() {
        return path.toString();
    }

    private static final class Field {

        private static final String SERVICE = "service";
        private static final String SAVED_AT = "savedAt";
        private static final String CLOCK_DIFFERENCE = "clockDifferenceMs";
        private static final String SNAPSHOT = "snapshotId";
        private static final String ENVIRONMENT = "environment";
        private static final String AUDIENCE = "audienceId";
        private static final String FLOW_VERSIONS = "flowVersions";
    }
}
