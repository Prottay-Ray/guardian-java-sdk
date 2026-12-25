package io.github.prottayray.guardian.spring.test.internal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Comes before the filter of Guardian. It gives a request the cookies that the user has now, and keeps those of the
 * response. Requests without a user stay as they are.
 */
final class UserFilter extends OncePerRequestFilter {

    private final Users users;
    private final RefusalMemory memory;

    UserFilter(Users users, RefusalMemory memory) {
        super();
        this.users = users;
        this.memory = memory;
    }

    /** The end of an asynchronous request can also be refused. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = Stream.ofNullable(request.getCookies())
                .flatMap(Stream::of)
                .filter(cookie -> SimulatedUser.COOKIE.equals(cookie.getName()))
                .map(Cookie::getValue)
                .findFirst()
                .orElse(null);
        if (id == null) {
            chain.doFilter(request, response);
            return;
        }
        SimulatedUser user = users.withId(id);
        boolean isAsyncEnd = isAsyncDispatch(request);
        if (!isAsyncEnd) {
            user.lastRequest().arrives();
        }
        memory.begin(user);
        try {
            // At its end, an asynchronous request already is the changed one.
            chain.doFilter(
                    isAsyncEnd
                            ? request
                            : new UserRequest(
                                    request, users.cookiePrefix(), user.jar().current()),
                    isAsyncEnd ? response : new UserResponse(response, user, users.cookiePrefix()));
        } finally {
            memory.end();
        }
    }

    /** Hears which cookies Guardian sets. */
    private static final class UserResponse extends HttpServletResponseWrapper {

        private final SimulatedUser user;
        private final String prefix;

        UserResponse(HttpServletResponse response, SimulatedUser user, String prefix) {
            super(response);
            this.user = user;
            this.prefix = prefix;
        }

        @Override
        public void addHeader(String name, String value) {
            if (HttpHeaders.SET_COOKIE.equalsIgnoreCase(name) && value.startsWith(prefix)) {
                user.jar().receive(value);
            }
            super.addHeader(name, value);
        }
    }
}
