package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;

// Leaves the runs where they are when an asynchronous request ended and nobody sent the held response.
final class AbandonedAsync implements AsyncListener {

    private final HeldResponse response;

    AbandonedAsync(HeldResponse response) {
        this.response = response;
    }

    @Override
    public void onComplete(AsyncEvent event) {
        response.abandon();
    }

    @Override
    public void onTimeout(AsyncEvent event) {
        // The application can still answer. In the end, onComplete is called.
    }

    @Override
    public void onError(AsyncEvent event) {
        // As with a timeout.
    }

    @Override
    public void onStartAsync(AsyncEvent event) {
        // The request adds a new listener then.
    }
}
