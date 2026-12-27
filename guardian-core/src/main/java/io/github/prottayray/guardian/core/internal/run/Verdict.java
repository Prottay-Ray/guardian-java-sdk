package io.github.prottayray.guardian.core.internal.run;

/** What a flow says about a request. */
public enum Verdict {
    ALLOWED,
    /** The order, the timing, a repetition or a check is wrong. */
    VIOLATION,
    /** An expression reads a body that is larger than the limit. */
    BODY_TOO_LARGE,
    /** Another request of the same run is being handled. */
    BUSY,
    /** The request belongs to the flow but to no run of it. */
    RUN_NOT_FOUND,
    /**
     * As {@link #RUN_NOT_FOUND}, but certainly because the client sent an older state of its run. The step may already
     * be done.
     */
    RUN_OUTDATED,
    /**
     * A lookup found a run, but the request may not use it now. The answer is the one for a missing run, because
     * others must not learn that a run has this value.
     */
    LOOKUP_REFUSED,
    /** Guardian cannot check the request. */
    UNAVAILABLE
}
