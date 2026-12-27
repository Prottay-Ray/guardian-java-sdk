package io.github.prottayray.guardian.core.internal.configuration;

public enum EnforcementMode {
    /** Only carries context. */
    CONTEXT_ONLY,
    /** Checks and reports, but never blocks. */
    MONITOR,
    /** Checks and blocks. */
    ENFORCE
}
