package io.github.prottayray.guardian.core.internal.configuration;

/** Where a run is after a stage. */
public enum StoragePolicy {
    /** Only in the encrypted cookie. */
    CLIENT,
    /** In Redis. */
    SERVER
}
