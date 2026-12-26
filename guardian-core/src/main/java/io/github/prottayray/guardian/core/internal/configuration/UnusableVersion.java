package io.github.prottayray.guardian.core.internal.configuration;

import java.util.UUID;

/** A delivered version that this SDK cannot use, for example because an expression does not compile. */
public record UnusableVersion(
        long flowId, String flowName, UUID versionId, long versionNumber, VersionProblem problem) {}
