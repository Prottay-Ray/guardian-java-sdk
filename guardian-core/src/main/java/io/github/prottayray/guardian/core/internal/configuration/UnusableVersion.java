package io.github.prottayray.guardian.core.internal.configuration;

/** A delivered version that this SDK cannot use, for example because an expression does not compile. */
public record UnusableVersion(long flowId, String flowName, long versionId, long versionNumber, String problem) {}
