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
    /** Guardian cannot check the request. */
    UNAVAILABLE
}
