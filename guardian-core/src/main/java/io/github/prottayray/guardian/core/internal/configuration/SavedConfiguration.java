package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import java.time.Instant;
import java.util.List;

/**
 * A complete configuration as it is saved.
 *
 * @param versions all versions that runs can have, each as {@link PackedJson}
 */
public record SavedConfiguration(DeliveredSettings settings, List<String> versions, Instant savedAt) {}
