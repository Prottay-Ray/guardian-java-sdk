package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.run.Caller;
import java.util.Map;

/**
 * A request as Guardian needs it.
 *
 * @param values what expressions read as {@code request}
 * @param caller who sent it
 */
public record IncomingRequest(Map<String, ?> values, RequestCookies cookies, Caller caller) {}
