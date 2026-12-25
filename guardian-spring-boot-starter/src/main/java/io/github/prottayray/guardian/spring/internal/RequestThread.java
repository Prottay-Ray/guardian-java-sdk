package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.ServletRequest;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

/**
 * Where the thread of a request is. The response of a server is not made for two threads, and filters before Guardian
 * still add headers after an asynchronous handler returned. Another thread must not add cookies at that moment.
 */
final class RequestThread {

    private static final String ATTRIBUTE = RequestThread.class.getName();
    private static final long LONGEST_WAIT_SECONDS = 5;

    // Not synchronized, because that would hold the carrier of a virtual thread.
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition left = lock.newCondition();
    private final boolean isLeavingSeen;
    private Place place = Place.OTHER_FILTERS;
    private final AtomicReference<Runnable> ending = new AtomicReference<>();
    private @Nullable Thread current;

    private RequestThread(boolean isLeavingSeen) {
        this.isLeavingSeen = isLeavingSeen;
    }

    /** For the first filter of all, which also calls {@link #leave}. */
    static RequestThread arrive(ServletRequest request) {
        if (request.getAttribute(ATTRIBUTE) instanceof RequestThread thread) {
            thread.arriveAt(Place.OTHER_FILTERS);
            return thread;
        }
        RequestThread thread = new RequestThread(true);
        thread.arriveAt(Place.OTHER_FILTERS);
        request.setAttribute(ATTRIBUTE, thread);
        return thread;
    }

    /** For a request that may not have been in the first filter. */
    static RequestThread of(ServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof RequestThread thread ? thread : new RequestThread(false);
    }

    /** The application gets the request now. */
    void enterApplication() {
        arriveAt(Place.APPLICATION);
    }

    /**
     * The application returned. Ends the request if it asked for that meanwhile.
     *
     * @param failed whether it failed afterwards. Then the server ends the request
     */
    void leaveApplication(boolean failed) {
        if (failed) {
            ending.set(null);
        }
        moveTo(isLeavingSeen ? Place.OTHER_FILTERS : Place.GONE);
    }

    /** All filters returned. Ends the request if the application asked for that meanwhile. */
    void leave() {
        moveTo(Place.GONE);
    }

    /** Ends the request at once, or on its own thread as long as that one is still busy with it. */
    void end(Runnable newEnding) {
        lock.lock();
        try {
            if (place != Place.GONE) {
                if (!ending.compareAndSet(null, newEnding)) {
                    throw new IllegalStateException("The asynchronous request was already completed");
                }
                return;
            }
        } finally {
            lock.unlock();
        }
        newEnding.run();
    }

    /** Whether the application ended the request, although this did not happen yet. */
    boolean isEnding() {
        return ending.get() != null;
    }

    /**
     * Adds headers while no other filter does. When the application still has the request, nobody waits for it, because it
     * may wait for the calling thread.
     */
    void addHeaders(Runnable work) {
        lock.lock();
        try {
            long remaining = TimeUnit.SECONDS.toNanos(LONGEST_WAIT_SECONDS);
            while (place == Place.OTHER_FILTERS && !Thread.currentThread().equals(current) && remaining > 0) {
                remaining = left.awaitNanos(remaining);
            }
            work.run();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            work.run();
        } finally {
            lock.unlock();
        }
    }

    private void arriveAt(Place next) {
        lock.lock();
        try {
            // An asynchronous request comes back on another thread.
            current = Thread.currentThread();
            place = next;
        } finally {
            lock.unlock();
        }
    }

    private void moveTo(Place next) {
        @Nullable Runnable now;
        lock.lock();
        try {
            place = next;
            now = ending.getAndSet(null);
            left.signalAll();
        } finally {
            lock.unlock();
        }
        if (now != null) {
            now.run();
        }
    }

    private enum Place {
        OTHER_FILTERS,
        APPLICATION,
        GONE
    }
}
