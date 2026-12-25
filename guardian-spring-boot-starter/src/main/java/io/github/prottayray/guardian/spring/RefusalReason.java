package io.github.prottayray.guardian.spring;

/** What was wrong with a request that a flow refused. Metrics have the same names in lower case. */
public enum RefusalReason {
    /** The request belongs to no run: the user has not started the flow, or the run has expired. */
    NO_RUN,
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
