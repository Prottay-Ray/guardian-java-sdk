package io.github.prottayray.guardian.core.internal.cookie;

import java.util.Map;

/**
 * What matters about the headers of a request.
 *
 * @param guardianCookies the values of the cookies of Guardian by name
 * @param headersSize characters of the request line and of all headers, including all cookies
 */
public record RequestCookies(Map<String, String> guardianCookies, long headersSize) {}
