package io.github.prottayray.guardian.core.internal.cookie;

import org.jspecify.annotations.Nullable;

/*
 * domain: the domain whose hosts share the cookies, null for only the host of the application
 * secure: false only for development without HTTPS
 * maxTotalSize: characters of all cookies of Guardian together
 * maxRequestHeadersSize: characters of all headers of a request, together with the cookies of the application
 */
public record CookieSettings(@Nullable String domain, boolean secure, long maxTotalSize, long maxRequestHeadersSize) {

    public String namePrefix() {
        if (!secure) {
            return "guardian-";
        }
        // Browsers accept the prefix __Host- only without a domain.
        return domain == null ? "__Host-guardian-" : "__Secure-guardian-";
    }

    String nameFor(long flowId) {
        return namePrefix() + flowId;
    }
}
