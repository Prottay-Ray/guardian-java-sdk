package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/*
 * Sends the held response before a request ends without coming back to the filter. The Servlet API decides how many
 * methods there are.
 */
@SuppressWarnings("PMD.TooManyMethods")
final class HeldAsyncContext implements AsyncContext {

    private static final Logger LOG = LoggerFactory.getLogger(HeldAsyncContext.class);

    private final AsyncContext context;
    private final HeldResponse response;
    private final RequestThread thread;

    HeldAsyncContext(AsyncContext context, HeldResponse response, RequestThread thread) {
        this.context = context;
        this.response = response;
        this.thread = thread;
    }

    // The same for a request that became asynchronous once more.
    HeldAsyncContext of(AsyncContext next) {
        return new HeldAsyncContext(next, response, thread);
    }

    @Override
    public void complete() {
        thread.end(this::finishAndComplete);
    }

    private void finishAndComplete() {
        try {
            response.finish();
        } catch (IOException exception) {
            LOG.debug("The client did not wait for the response", exception);
        } finally {
            context.complete();
        }
    }

    @Override
    public ServletRequest getRequest() {
        return context.getRequest();
    }

    @Override
    public ServletResponse getResponse() {
        return context.getResponse();
    }

    @Override
    public boolean hasOriginalRequestAndResponse() {
        return context.hasOriginalRequestAndResponse();
    }

    @Override
    public void dispatch() {
        context.dispatch();
    }

    @Override
    public void dispatch(String path) {
        context.dispatch(path);
    }

    @Override
    public void dispatch(ServletContext servletContext, String path) {
        context.dispatch(servletContext, path);
    }

    @Override
    public void start(Runnable task) {
        context.start(task);
    }

    @Override
    public void addListener(AsyncListener listener) {
        context.addListener(new HeldAsyncListener(listener, this));
    }

    @Override
    public void addListener(AsyncListener listener, ServletRequest request, ServletResponse asyncResponse) {
        context.addListener(new HeldAsyncListener(listener, this), request, asyncResponse);
    }

    @Override
    public <T extends AsyncListener> T createListener(Class<T> type) throws ServletException {
        return context.createListener(type);
    }

    @Override
    public void setTimeout(long timeout) {
        context.setTimeout(timeout);
    }

    @Override
    public long getTimeout() {
        return context.getTimeout();
    }
}
