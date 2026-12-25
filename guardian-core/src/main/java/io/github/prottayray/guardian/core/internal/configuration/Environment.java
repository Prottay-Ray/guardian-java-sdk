package io.github.prottayray.guardian.core.internal.configuration;

/** The environment that the credential of this application belongs to. */
public record Environment(long id, String name, EnvironmentType type) {}
