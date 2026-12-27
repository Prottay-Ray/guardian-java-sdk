package io.github.prottayray.guardian.core.internal.run;

/**
 * The version whose rules a flow applied to a request.
 *
 * @param isOfRun whether a run has this version. Otherwise it is the one for new runs, because the request has no run
 *     that it can continue
 */
record DecidingVersion(long number, boolean isOfRun) {}
