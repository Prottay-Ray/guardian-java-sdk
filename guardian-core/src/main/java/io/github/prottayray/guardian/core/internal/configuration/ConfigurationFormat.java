package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * Writes a saved configuration as text. The first line has a signature, so that nobody without the key can change what
 * is enforced. The rest is JSON.
 */
public final class ConfigurationFormat {

    private static final String NAME = "guardian-configuration-3";
    private static final String ALGORITHM = "HmacSHA256";
    private static final int HEADER_PARTS = 4;
    private static final String NOT_READABLE = "It was not written by this version of Guardian";

    private final KeyRing keyRing;
    private final String serviceName;
    private final @Nullable String audienceId;
    private final String credentialId;

    /**
     * Creates the format.
     *
     * @param audienceId the audience in the properties of this application, or null
     * @param credentialId the credential of this application, which belongs to one environment
     */
    public ConfigurationFormat(KeyRing keyRing, String serviceName, @Nullable String audienceId, String credentialId) {
        this.keyRing = keyRing;
        this.serviceName = serviceName;
        this.audienceId = audienceId;
        this.credentialId = credentialId;
    }

    /** Differs for applications that get different flows in the same environment. Neither name can have a slash. */
    public String owner() {
        return serviceName + "/" + Objects.requireNonNullElse(audienceId, "");
    }

    public String credentialId() {
        return credentialId;
    }

    /** Names the format and the key that signs. */
    public String id() {
        return NAME + " " + keyRing.activeId();
    }

    public String write(SavedConfiguration configuration) throws IOException {
        try {
            String environmentId = configuration
                    .settings()
                    .environment()
                    .required("id", JsonType.NUMBER)
                    .toString();
            String content = toJson(configuration);
            String signature = sign(content, environmentId, keyRing.activeId());
            return String.join(" ", NAME, environmentId, keyRing.activeId(), signature) + "\n" + content;
        } catch (JsonException exception) {
            throw new IOException("The configuration has no environment", exception);
        }
    }

    /**
     * Reads what {@link #write} returned.
     *
     * @throws IOException when it is something else, or was changed. The message says which
     */
    public SavedConfiguration read(String text) throws IOException {
        String[] parts = text.split("\n", 2);
        String[] header = parts[0].split(" ", -1);
        if (parts.length != 2 || header.length != HEADER_PARTS || !NAME.equals(header[0])) {
            throw new IOException(NOT_READABLE);
        }
        String expected = sign(parts[1], header[1], header[2]);
        if (!MessageDigest.isEqual(toBytes(expected), toBytes(header[HEADER_PARTS - 1]))) {
            throw new IOException("It was changed, or written with another key or for another audience");
        }
        try {
            return fromJson(JsonObject.read(toBytes(parts[1])));
        } catch (JsonException exception) {
            throw new IOException(NOT_READABLE, exception);
        }
    }

    private String toJson(SavedConfiguration configuration) {
        DeliveredSettings settings = configuration.settings();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put(Field.SERVICE, serviceName);
        json.put(Field.CREDENTIAL, credentialId);
        json.put(Field.SAVED_AT, configuration.savedAt().toString());
        json.put(Field.CLOCK_DIFFERENCE, settings.clockDifference().toMillis());
        json.put(Field.SNAPSHOT, settings.snapshotId());
        json.put(Field.ENVIRONMENT, settings.environment().values());
        json.put(Field.AUDIENCE, settings.audienceId());
        json.put(Field.FLOWS, settings.flows().stream().map(JsonObject::values).toList());
        json.put(Field.VERSIONS, configuration.versions());
        return new String(JsonWriter.write(json), StandardCharsets.UTF_8);
    }

    private SavedConfiguration fromJson(JsonObject json) throws JsonException, IOException {
        if (!serviceName.equals(json.required(Field.SERVICE, JsonType.TEXT))) {
            throw new IOException("It belongs to another service");
        }
        DeliveredSettings settings = new DeliveredSettings(
                json.required(Field.SNAPSHOT, JsonType.TEXT),
                json.required(Field.ENVIRONMENT, JsonType.OBJECT),
                json.optional(Field.AUDIENCE, JsonType.TEXT).orElse(null),
                json.required(Field.FLOWS, JsonType.listOf(JsonType.OBJECT)),
                Duration.ofMillis(json.required(Field.CLOCK_DIFFERENCE, JsonType.NUMBER)));
        return new SavedConfiguration(
                settings,
                json.required(Field.VERSIONS, JsonType.listOf(JsonType.TEXT)),
                json.required(Field.SAVED_AT, JsonType.TIME),
                credentialId.equals(
                        json.optional(Field.CREDENTIAL, JsonType.TEXT).orElse("")));
    }

    private String sign(String content, String environmentId, String keyId) throws IOException {
        try {
            KeyScope scope = new KeyScope(Long.parseLong(environmentId), audienceId);
            byte[] key = keyRing.deriveAll(KeyPurpose.CONFIGURATION, scope).get(keyId);
            if (key == null) {
                throw new IOException("It was written with the key \"" + keyId + "\", which is not configured");
            }
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(toBytes(content)));
        } catch (NumberFormatException exception) {
            throw new IOException(NOT_READABLE, exception);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Every Java runtime supports " + ALGORITHM, exception);
        }
    }

    private static byte[] toBytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static final class Field {

        private static final String SERVICE = "service";
        private static final String CREDENTIAL = "credentialId";
        private static final String SAVED_AT = "savedAt";
        private static final String CLOCK_DIFFERENCE = "clockDifferenceMs";
        private static final String SNAPSHOT = "snapshotId";
        private static final String ENVIRONMENT = "environment";
        private static final String AUDIENCE = "audienceId";
        private static final String FLOWS = "flows";
        private static final String VERSIONS = "flowVersions";
    }
}
