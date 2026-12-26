package io.github.prottayray.guardian.core.internal.configuration;

/** Where a run is after a stage. */
public enum StoragePolicy {
    /** Client-side: the client of the user keeps the run, encrypted. */
    CLIENT,
    /** Server-side: a store of the services keeps the run. */
    SERVER
}
