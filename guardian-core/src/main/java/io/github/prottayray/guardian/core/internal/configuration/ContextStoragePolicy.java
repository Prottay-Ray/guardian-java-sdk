package io.github.prottayray.guardian.core.internal.configuration;

/** Where the context of a run is kept after a stage. */
public enum ContextStoragePolicy {
    /** In the encrypted cookie. */
    CLIENT,
    /** In Redis. */
    SERVER
}
