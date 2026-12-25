package io.github.prottayray.guardian.spring.test.internal;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;

/** A request with other cookies of Guardian. Those of the application stay. */
final class UserRequest extends HttpServletRequestWrapper {

    private final List<Cookie> cookies = new ArrayList<>();

    /**
     * Changes a request.
     *
     * @param prefix what the names of all cookies of Guardian start with
     * @param guardianCookies the names and values of the new ones
     */
    UserRequest(HttpServletRequest request, String prefix, Map<String, String> guardianCookies) {
        super(request);
        Stream.of(request.getCookies())
                .filter(cookie ->
                        !cookie.getName().startsWith(prefix) && !SimulatedUser.COOKIE.equals(cookie.getName()))
                .forEach(cookies::add);
        guardianCookies.forEach((name, value) -> cookies.add(new Cookie(name, value)));
    }

    // The interface wants an array, and null when there is no cookie.
    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    @Override
    public Cookie @Nullable [] getCookies() {
        return cookies.isEmpty() ? null : cookies.toArray(Cookie[]::new);
    }

    @Override
    public @Nullable String getHeader(String name) {
        return HttpHeaders.COOKIE.equalsIgnoreCase(name) ? cookieHeader() : super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        return HttpHeaders.COOKIE.equalsIgnoreCase(name)
                ? Collections.enumeration(Stream.ofNullable(cookieHeader()).toList())
                : super.getHeaders(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        return Collections.enumeration(Collections.list(super.getHeaderNames()).stream()
                .filter(name -> !cookies.isEmpty() || !HttpHeaders.COOKIE.equalsIgnoreCase(name))
                .toList());
    }

    private @Nullable String cookieHeader() {
        return cookies.isEmpty()
                ? null
                : cookies.stream()
                        .map(cookie -> cookie.getName() + "=" + cookie.getValue())
                        .collect(Collectors.joining("; "));
    }
}
