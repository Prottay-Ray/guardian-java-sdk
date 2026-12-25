package io.github.prottayray.guardian.core.internal.cookie;

/**
 * How cookies are set.
 *
 * @param secure false only for development without HTTPS
 * @param maxTotalSize characters of all cookies of Guardian together
 * @param maxRequestHeadersSize characters of all headers of a request, together with the cookies of the application
 */
public record CookieSettings(boolean secure, long maxTotalSize, long maxRequestHeadersSize) {

    /** What the names of all cookies of Guardian start with. */
    public String namePrefix() {
        return secure ? "__Host-guardian-" : "guardian-";
    }

    String nameFor(long flowId) {
        return namePrefix() + flowId;
    }
}
