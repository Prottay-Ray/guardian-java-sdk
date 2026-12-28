package io.github.prottayray.guardian.core.internal.cookie;

import java.util.Map;

// headersSize counts the characters of the request line and of all headers, including all cookies.
public record RequestCookies(Map<String, String> guardianCookies, long headersSize) {}
