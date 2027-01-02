package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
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

// Notices when all other filters are done with an asynchronous request.
public final class FirstFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(FirstFilter.class);

    private final Defects defects;

    public FirstFilter(LimitedLog log) {
        super();
        this.defects = new Defects(LOG, log);
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        AtomicReference<@Nullable RequestThread> arrived = new AtomicReference<>();
        defects.contain(
                "Cookies of an asynchronous request can come too late",
                () -> arrived.set(RequestThread.arrive(request)));
        // Not from the request, which the server can use for another one by then.
        RequestThread thread = arrived.get();
        try {
            chain.doFilter(request, response);
        } finally {
            if (thread != null) {
                defects.contain("An asynchronous request can end late", thread::leave);
            }
        }
    }
}
