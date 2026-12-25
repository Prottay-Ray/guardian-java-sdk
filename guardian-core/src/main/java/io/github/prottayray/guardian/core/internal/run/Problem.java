package io.github.prottayray.guardian.core.internal.run;

/**
 * Why a flow does not allow a request.
 *
 * @param text for the log, with names and IDs but without values
 */
public record Problem(Rule rule, String text) {}
