package io.github.prottayray.guardian.core.internal.configuration;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A flow whose setting this SDK cannot read, for example because it has a mode that did not exist yet.
 *
 * @param publishedVersionId null when it cannot be read either, or has no stage in this service
 * @param problem for the log
 * @param usesLastSetting whether the flow goes on with the last setting that could be read. Otherwise it checks nothing
 */
public record UnreadableSetting(
        long flowId, String flowName, @Nullable UUID publishedVersionId, String problem, boolean usesLastSetting) {}
