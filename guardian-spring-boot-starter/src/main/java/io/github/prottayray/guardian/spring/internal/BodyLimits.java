package io.github.prottayray.guardian.spring.internal;

/**
 * How much of a body is kept in memory.
 *
 * @param request bytes of a request body that expressions can read
 * @param response bytes of a response that are held back until the run is saved
 */
public record BodyLimits(int request, int response) {}
