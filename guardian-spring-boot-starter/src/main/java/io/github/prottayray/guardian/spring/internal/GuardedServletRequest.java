package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;

/** Lets the held response end with an asynchronous context. */
final class GuardedServletRequest extends RereadableRequest {

    private @Nullable HeldResponse response;
    private @Nullable RequestThread thread;

    GuardedServletRequest(HttpServletRequest request, int bodyLimit) {
        super(request, bodyLimit);
    }

    void hold(HeldResponse heldResponse, RequestThread requestThread) {
        response = heldResponse;
        thread = requestThread;
    }

    @Override
    public AsyncContext startAsync() {
        return response == null ? super.startAsync() : startAsync(this, response);
    }

    @Override
    public AsyncContext startAsync(ServletRequest asyncRequest, ServletResponse asyncResponse) {
        AsyncContext context = super.startAsync(asyncRequest, asyncResponse);
        if (response == null || thread == null) {
            return context;
        }
        // For a request that ends in another way, such as a timeout.
        context.addListener(new AbandonedAsync(response));
        return new HeldAsyncContext(context, response, thread);
    }

    /** Also false when the application completed the request, but its thread has not ended it yet. */
    @Override
    public boolean isAsyncStarted() {
        return super.isAsyncStarted() && (thread == null || !thread.isEnding());
    }

    // A server throws an exception when the request is not asynchronous, but MockMvc expects null then.
    @Override
    public @Nullable AsyncContext getAsyncContext() {
        AsyncContext context = super.getAsyncContext();
        return response == null || thread == null || context == null
                ? context
                : new HeldAsyncContext(context, response, thread);
    }
}
