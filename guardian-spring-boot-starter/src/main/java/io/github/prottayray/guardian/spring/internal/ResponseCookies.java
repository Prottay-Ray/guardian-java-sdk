package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

// Moves the runs of a request on, and tells the browser.
final class ResponseCookies {

    private final CookieSettings settings;

    ResponseCookies(CookieSettings settings) {
        this.settings = settings;
    }

    void move(GuardedRequest guarded, HeldResponse response, boolean isComplete) {
        add(guarded, guarded.complete(response.getStatus(), ResponseValues.of(response, isComplete)), response);
    }

    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void add(GuardedRequest guarded, List<CookieChange> changes, HeldResponse response) {
        try {
            changes.stream()
                    .map(this::toHeader)
                    .toList()
                    .forEach(cookie -> response.addHeader(HttpHeaders.SET_COOKIE, cookie));
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            guarded.reportUnsent(defect);
        }
    }

    private String toHeader(CookieChange change) {
        return ResponseCookie.from(change.name(), change.value())
                .maxAge(change.maxAge())
                .path("/")
                .domain(settings.domain())
                .secure(settings.secure())
                .httpOnly(true)
                .sameSite("Lax")
                .build()
                .toString();
    }
}
