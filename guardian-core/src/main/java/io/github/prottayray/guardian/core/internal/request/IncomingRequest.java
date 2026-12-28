package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.run.Caller;
import java.util.Map;

// The values are what expressions read as request.
public record IncomingRequest(Map<String, ?> values, RequestCookies cookies, Caller caller) {}
