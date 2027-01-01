package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import java.io.IOException;

// Gives a listener of the application the context that sends the held response, instead of the one of the server.
final class HeldAsyncListener implements AsyncListener {

    private final AsyncListener listener;
    private final HeldAsyncContext context;

    HeldAsyncListener(AsyncListener listener, HeldAsyncContext context) {
        this.listener = listener;
        this.context = context;
    }

    @Override
    public void onComplete(AsyncEvent event) throws IOException {
        listener.onComplete(held(event));
    }

    @Override
    public void onTimeout(AsyncEvent event) throws IOException {
        listener.onTimeout(held(event));
    }

    @Override
    public void onError(AsyncEvent event) throws IOException {
        listener.onError(held(event));
    }

    @Override
    public void onStartAsync(AsyncEvent event) throws IOException {
        // This event has the new context, which the listener can be added to.
        AsyncEvent next = new AsyncEvent(
                context.of(event.getAsyncContext()),
                event.getSuppliedRequest(),
                event.getSuppliedResponse(),
                event.getThrowable());
        listener.onStartAsync(next);
    }

    private AsyncEvent held(AsyncEvent event) {
        return new AsyncEvent(context, event.getSuppliedRequest(), event.getSuppliedResponse(), event.getThrowable());
    }
}
