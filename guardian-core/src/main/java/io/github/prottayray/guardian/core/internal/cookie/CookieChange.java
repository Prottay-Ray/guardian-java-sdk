package io.github.prottayray.guardian.core.internal.cookie;

import java.time.Duration;

// An empty value removes the cookie.
public record CookieChange(String name, String value, Duration maxAge) {

    static CookieChange remove(String name) {
        return new CookieChange(name, "", Duration.ZERO);
    }

    boolean isRemoval() {
        return value.isEmpty();
    }

    // Without the value, so that it cannot get into a log.
    @Override
    public String toString() {
        return (isRemoval() ? "Remove " : "Set ") + name;
    }
}
