package io.github.prottayray.guardian.core.internal.run;

/** What a request or its response did not fulfil. {@code flow-examples.json} uses the same names. */
public enum Rule {
    /** A request matcher failed, so nobody knows which stage the request is. */
    MATCHER,
    /** The request belongs to no run. */
    RUN,
    /** The client sent an older state of its run, which has moved on in the store since then, or ended there. */
    OUTDATED,
    /** The run belongs to another user. The client must not learn that it exists. */
    OWNER,
    /**
     * The flow is enforced now, but was not when the run broke a rule, or moved on without a check. Nobody knows whether
     * the run is worth anything.
     */
    BEFORE_ENFORCE,
    /** The run may not come here from the stage where it is. */
    ORDER,
    /** The stage was done too often, or the one before it not often enough. */
    REPETITION,
    TOO_EARLY,
    TOO_LATE,
    REQUEST_CHECK,
    RESPONSE_CHECK,
    /** The application threw an exception, or the status says that it failed and the stage has no response check. */
    RESPONSE_STATUS,
    /** Another request of the same run is being handled. */
    BUSY,
    /** No version of the flow can be used here, so nobody knows the rules. Decision 4 has the reasons. */
    VERSION,
    /** Guardian could not check the request or save its run. */
    UNAVAILABLE
}
