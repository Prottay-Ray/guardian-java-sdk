package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A complete configuration as it is saved.
 *
 * @param versions all versions that runs can have, each as {@link PackedJson}
 * @param isOfThisCredential whether the credential of this application has got it, so that its environment is certain
 */
public record SavedConfiguration(
        DeliveredSettings settings, List<String> versions, Instant savedAt, boolean isOfThisCredential) {

    /** For comparisons. The format has checked that it is there. */
    public Object environmentId() {
        return Objects.requireNonNull(settings.environment().values().get("id"));
    }

    /** For people. */
    public String environmentName() {
        return "\"" + settings.environment().values().get("name") + "\" (ID " + environmentId() + ")";
    }

    /** The same, when it is known in another way that the credential fits. */
    public SavedConfiguration ofThisCredential() {
        return new SavedConfiguration(settings, versions, savedAt, true);
    }
}
