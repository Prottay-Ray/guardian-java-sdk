package io.github.prottayray.guardian.spring;

/**
 * Why Guardian blocked a request. The name is the code that the client receives.
 *
 * <p>A later version can add reasons, so a {@code switch} needs a {@code default}.
 */
public enum BlockedReason {
    /** The request came in the wrong order, too early, too late or too often, or it failed a check. */
    FLOW_VIOLATION(409),
    /**
     * The user has no run of this flow, or it has expired or ended. When it can have ended, look for the result before
     * the user starts again.
     */
    FLOW_RUN_NOT_FOUND(409),
    /**
     * The client sent an older state of a run that has moved on since then, or ended. Mostly the step is already done,
     * and only its response got lost. So look for the result before the user starts again.
     */
    FLOW_RUN_OUTDATED(409),
    /** Another request of the same run is being handled. */
    FLOW_RUN_BUSY(409),
    /** The body is larger than Guardian can check. */
    FLOW_BODY_TOO_LARGE(413),
    /** Guardian cannot check the request at the moment. The client can try again. */
    FLOW_UNAVAILABLE(503);

    private final int status;

    BlockedReason(int status) {
        this.status = status;
    }

    /** The HTTP status that fits. */
    public int status() {
        return status;
    }
}
