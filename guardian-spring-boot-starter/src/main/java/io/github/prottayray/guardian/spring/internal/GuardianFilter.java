package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.spring.BlockedReason;
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/*
 * Checks requests before the application handles them, and moves their runs on afterwards. No defect of Guardian may get
 * out of here. Decision 28 has the rules.
 */
public final class GuardianFilter extends OncePerRequestFilter {

    private static final String EXCHANGE = GuardianFilter.class.getName() + ".exchange";
    private static final String UNCHECKED = GuardianFilter.class.getName() + ".unchecked";
    private static final Logger LOG = LoggerFactory.getLogger(GuardianFilter.class);

    private final FlowGuard guard;
    private final BlockedRequestHandler blockedRequestHandler;
    private final FilterSettings settings;
    private final TimeListener times;
    private final Defects defects;
    private final ResponseCookies cookies;

    public GuardianFilter(
            FlowGuard guard,
            BlockedRequestHandler blockedRequestHandler,
            FilterSettings settings,
            TimeListener times,
            LimitedLog log) {
        super();
        this.guard = guard;
        this.blockedRequestHandler = blockedRequestHandler;
        this.settings = settings;
        this.times = times;
        this.defects = new Defects(LOG, log);
        this.cookies = new ResponseCookies(settings.cookies());
    }

    // The end of an asynchronous request comes back here.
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
        if (request.getAttribute(UNCHECKED) != null) {
            // An asynchronous request comes back after its handler, which is too late to block it.
            chain.doFilter(request, response);
            return;
        }
        GuardedServletRequest wrapped =
                new GuardedServletRequest(request, settings.limits().request());
        GuardedRequest guarded = check(wrapped);
        Exchange exchange = guarded == null ? null : prepare(guarded, wrapped, response);
        // Without a wrapper when nobody needs one, so that nothing changes for other requests.
        HttpServletRequest next = wrapped.isNeeded() ? wrapped : request;
        if (exchange != null) {
            handle(exchange, wrapped, exchange.response(), chain);
        } else if (guarded != null && guarded.blockedWith().isPresent()) {
            BlockedReason reason = BlockedReasons.of(guarded.blockedWith().get());
            response.setStatus(reason.status());
            blockedRequestHandler.handle(next, response, reason);
        } else {
            chain.doFilter(next, response);
        }
    }

    // Null when the request belongs to no flow, and also after a defect, because then nobody knows whether it does.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private @Nullable GuardedRequest check(GuardedServletRequest request) {
        long begin = System.nanoTime();
        GuardedRequest guarded;
        try {
            guarded = guard.check(ServletValues.of(
                            request,
                            settings.cookies().namePrefix(),
                            settings.callers().of(request)))
                    .orElse(null);
        } catch (RuntimeException | LinkageError | StackOverflowError defect) {
            guard.reportUnchecked(defect);
            defects.contain(
                    "An asynchronous request can be checked too late", () -> request.setAttribute(UNCHECKED, true));
            return null;
        }
        times.worked(
                guarded == null ? TimeListener.Step.MATCH : TimeListener.Step.CHECK,
                System.nanoTime() - begin - request.nanosecondsOfReading());
        return guarded;
    }

    // Null when no run can move on, so nobody has to look at the response.
    private @Nullable Exchange prepare(
            GuardedRequest guarded, GuardedServletRequest request, HttpServletResponse response) {
        AtomicReference<@Nullable Exchange> prepared = new AtomicReference<>();
        guarded.giveUpAfterDefect("The response of a request could not be held back", () -> {
            if (guarded.canMoveRuns()) {
                RequestThread thread = RequestThread.of(request);
                HeldResponse held = new HeldResponse(
                        response,
                        settings.limits().response(),
                        (sent, isComplete) -> moveRuns(guarded, thread, sent, isComplete),
                        () -> abandon(guarded));
                Exchange exchange = new Exchange(guarded, held, thread);
                request.setAttribute(EXCHANGE, exchange);
                // Last, because nothing may be held when the request goes on without Guardian.
                request.hold(held, thread);
                prepared.set(exchange);
            }
        });
        return prepared.get();
    }

    private void handle(Exchange exchange, HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        defects.contain("FlowContext can be empty", () -> {
            CurrentFlowContext.set(exchange.guarded().context());
            exchange.thread().enterApplication();
        });
        boolean returned = false;
        try {
            chain.doFilter(request, response);
            returned = true;
        } finally {
            CurrentFlowContext.clear();
            if (!returned) {
                // An exception of the application leaves the run where it was, and what was written is dropped.
                exchange.response().abandon();
                leave(exchange, true);
            }
        }
        if (!request.isAsyncStarted()) {
            exchange.response().finish();
        }
        leave(exchange, false);
    }

    private void leave(Exchange exchange, boolean failed) {
        defects.contain(
                "An asynchronous request can end late", () -> exchange.thread().leaveApplication(failed));
    }

    // Never fails, because the response of the application comes next.
    private void moveRuns(GuardedRequest guarded, RequestThread thread, HeldResponse response, boolean isComplete) {
        long begin = System.nanoTime();
        defects.contain(
                "The runs of a request could not move on",
                () -> thread.addHeaders(() -> cookies.move(guarded, response, isComplete)));
        // Has no effect unless that failed.
        abandon(guarded);
        times.worked(TimeListener.Step.SAVE, System.nanoTime() - begin);
    }

    private void abandon(GuardedRequest guarded) {
        defects.contain("The runs of a request could not be released", guarded::abandon);
    }

    // What an asynchronous request needs when it comes back.
    private record Exchange(GuardedRequest guarded, HeldResponse response, RequestThread thread) {}
}
