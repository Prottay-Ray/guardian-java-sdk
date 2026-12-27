package io.github.prottayray.guardian.spring;

/**
 * What was wrong with a request that a flow refused. Metrics have the same names in lower case.
 *
 * <p>A later version can add reasons, so a {@code switch} needs a {@code default}.
 */
public enum RefusalReason {
    /** The request belongs to no run: the user has not started the flow, or the run has expired. */
    NO_RUN,
    /**
     * The client sent an older state of a run with server-side storage, which has moved on since then, or ended. Mostly
     * the stage is already done, and the client sent it again.
     */
    OUTDATED,
    /**
     * The run belongs to another user, or to a user while nobody is signed in. The client receives the same as for
     * {@link #NO_RUN}, so it does not learn that the run exists.
     */
    OWNER,
    /**
     * The flow is enforced now, but its run broke a rule in {@code MONITOR}, or moved on in {@code CONTEXT_ONLY}, where
     * nothing is checked. The user has to start the flow again.
     */
    BEFORE_ENFORCE,
    /** The stage cannot follow the one before it. */
    ORDER,
    /** The stage was done too often, or the one before it not often enough. */
    REPETITION,
    TOO_EARLY,
    TOO_LATE,
    /** The request check of the stage failed. */
    REQUEST_CHECK,
    /** A request matcher failed, so nobody knows which stage the request is. */
    MATCHER,
    /** An expression needs a body that is larger than {@code guardian.body.max-request-size}. */
    BODY_TOO_LARGE,
    /** Another request of the same run is being handled. */
    BUSY,
    /** Guardian cannot check the request, for example because Redis does not answer. */
    UNAVAILABLE
}
