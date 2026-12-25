package io.github.prottayray.guardian.core.internal.configuration;

/** Allows one stage to follow another. */
public record Connector(long fromStageId, long toStageId) {}
