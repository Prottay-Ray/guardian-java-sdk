package io.github.prottayray.guardian.core.internal.configuration;

/** How the run of a request is found. */
public enum ResolutionPolicy {
    /** Starts a new run. */
    INITIALIZE,
    COOKIE_ONLY,
    IDENTIFIER_ONLY,
    COOKIE_OR_IDENTIFIER
}
