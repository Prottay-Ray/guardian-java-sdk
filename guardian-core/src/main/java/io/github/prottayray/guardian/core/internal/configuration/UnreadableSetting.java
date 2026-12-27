package io.github.prottayray.guardian.core.internal.configuration;

import java.util.List;
import java.util.UUID;

/**
 * A flow whose setting this SDK cannot read, for example because it has a mode that did not exist yet.
 *
 * @param versionIds the version that waits and the published one, as far as they can be read and have a stage in this
 *     service
 * @param problem for the log
 * @param usesLastSetting whether the flow goes on with the last setting that could be read. Otherwise it checks nothing
 */
public record UnreadableSetting(
        long flowId, String flowName, List<UUID> versionIds, String problem, boolean usesLastSetting) {}
