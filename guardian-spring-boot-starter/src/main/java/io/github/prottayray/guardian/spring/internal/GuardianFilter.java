package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import io.github.prottayray.guardian.spring.BlockedReason;
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.filter.OncePerRequestFilter;

/** Checks requests before the application handles them, and moves their runs on afterwards. */
public final class GuardianFilter extends OncePerRequestFilter {

    private static final String EXCHANGE = GuardianFilter.class.getName() + ".exchange";

    private final FlowGuard guard;
    private final BlockedRequestHandler blockedRequestHandler;
    private final FilterSettings settings;
    private final TimeListener times;

    public GuardianFilter(
            FlowGuard guard, BlockedRequestHandler blockedRequestHandler, FilterSettings settings, TimeListener times) {
        super();
        this.guard = guard;
        this.blockedRequestHandler = blockedRequestHandler;
        this.settings = settings;
        this.times = times;
    }

    /** The end of an asynchronous request comes back here. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getAttribute(EXCHANGE) instanceof Exchange exchange) {
            // The request and the response are already the wrapped ones.
            handle(exchange, request, response, chain);
            return;
        }
        GuardedServletRequest wrapped =
                new GuardedServletRequest(request, settings.limits().request());
        GuardedRequest guarded = check(wrapped);
        // Without a wrapper when nobody needs one, so that nothing changes for other requests.
        HttpServletRequest next = wrapped.isNeeded() ? wrapped : request;
        if (guarded == null) {
            chain.doFilter(next, response);
        } else if (guarded.blockedWith().isPresent()) {
            BlockedReason reason = reasonFor(guarded.blockedWith().get());
            response.setStatus(reason.status());
            blockedRequestHandler.handle(next, response, reason);
        } else if (guarded.canMoveRuns()) {
            RequestThread thread = RequestThread.of(request);
            HeldResponse held = new HeldResponse(
                    response,
                    settings.limits().response(),
                    (sent, isComplete) -> thread.addHeaders(() -> moveRuns(guarded, sent, isComplete)),
                    guarded::abandon);
            wrapped.hold(held, thread);
            Exchange exchange = new Exchange(guarded, held, thread);
            request.setAttribute(EXCHANGE, exchange);
            handle(exchange, wrapped, held, chain);
        } else {
            chain.doFilter(next, response);
        }
    }

    private @Nullable GuardedRequest check(GuardedServletRequest request) {
        long begin = System.nanoTime();
        GuardedRequest guarded = guard.check(ServletValues.of(
                        request,
                        settings.cookies().namePrefix(),
                        settings.callers().of(request)))
                .orElse(null);
        times.worked(
                guarded == null ? TimeListener.Step.MATCH : TimeListener.Step.CHECK,
                System.nanoTime() - begin - request.nanosecondsOfReading());
        return guarded;
    }

    private static void handle(
            Exchange exchange, HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        CurrentFlowContext.set(exchange.guarded().context());
        exchange.thread().enterApplication();
        boolean returned = false;
        try {
            chain.doFilter(request, response);
            returned = true;
        } finally {
            CurrentFlowContext.clear();
            if (!returned) {
                // An exception of the application leaves the run where it was, and what was written is dropped.
                exchange.response().abandon();
                exchange.thread().leaveApplication(true);
            }
        }
        if (!request.isAsyncStarted()) {
            exchange.response().finish();
        }
        exchange.thread().leaveApplication(false);
    }

    private void moveRuns(GuardedRequest guarded, HeldResponse response, boolean isComplete) {
        long begin = System.nanoTime();
        guarded.complete(response.getStatus(), ResponseValues.of(response, isComplete))
                .forEach(change -> response.addHeader(HttpHeaders.SET_COOKIE, toHeader(change)));
        times.worked(TimeListener.Step.SAVE, System.nanoTime() - begin);
    }

    private String toHeader(CookieChange change) {
        CookieSettings cookies = settings.cookies();
        return ResponseCookie.from(change.name(), change.value())
                .maxAge(change.maxAge())
                .path("/")
                .domain(cookies.domain())
                .secure(cookies.secure())
                .httpOnly(true)
                .sameSite("Lax")
                .build()
                .toString();
    }

    private static BlockedReason reasonFor(Verdict verdict) {
        return switch (verdict) {
            case RUN_NOT_FOUND, LOOKUP_REFUSED -> BlockedReason.FLOW_RUN_NOT_FOUND;
            case RUN_OUTDATED -> BlockedReason.FLOW_RUN_OUTDATED;
            case BUSY -> BlockedReason.FLOW_RUN_BUSY;
            case BODY_TOO_LARGE -> BlockedReason.FLOW_BODY_TOO_LARGE;
            case UNAVAILABLE -> BlockedReason.FLOW_UNAVAILABLE;
            case VIOLATION, ALLOWED -> BlockedReason.FLOW_VIOLATION;
        };
    }

    /** What an asynchronous request needs when it comes back. */
    private record Exchange(GuardedRequest guarded, HeldResponse response, RequestThread thread) {}
}
