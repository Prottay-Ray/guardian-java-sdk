package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Remembers an error or a redirect, because the original would send the headers at once. */
// The Servlet API decides how many methods there are.
@SuppressWarnings("PMD.TooManyMethods")
abstract class DeferredEndResponse extends HttpServletResponseWrapper {

    private static final byte[] NO_BODY = {};

    private @Nullable Ending ending;
    private int endingStatus;
    private @Nullable String redirectLocation;

    DeferredEndResponse(HttpServletResponse response) {
        super(response);
    }

    /** Whether the headers can be sent already. */
    abstract boolean isReleased();

    /** Takes what the application wrote so far. */
    abstract byte[] takeBody();

    /** Whether the application answered with an error or a redirect. */
    final boolean hasEnding() {
        return ending != null;
    }

    /** Where the application redirects to. The header is not there yet. */
    final Optional<String> redirectLocation() {
        return Optional.ofNullable(redirectLocation);
    }

    final void sendEnding() throws IOException {
        if (ending != null) {
            ending.send();
        }
    }

    final void requireOpen() {
        if (isCommitted()) {
            throw new IllegalStateException("The response was already sent");
        }
    }

    @Override
    public boolean isCommitted() {
        return hasEnding() || super.isCommitted();
    }

    @Override
    public int getStatus() {
        return hasEnding() ? endingStatus : super.getStatus();
    }

    @Override
    public void sendError(int status) throws IOException {
        endWith(status, () -> super.sendError(status));
    }

    @Override
    public void sendError(int status, String message) throws IOException {
        endWith(status, () -> super.sendError(status, message));
    }

    @Override
    public void sendRedirect(String location) throws IOException {
        endWith(SC_FOUND, () -> super.sendRedirect(location));
        redirectLocation = location;
    }

    // The next three methods come with Servlet 6.1. The SDK is compiled with 6.0, so they cannot call the original.
    @SuppressWarnings("PMD.PublicMemberInNonPublicType")
    public void sendRedirect(String location, int status) throws IOException {
        sendRedirect(location, status, true);
    }

    @SuppressWarnings("PMD.PublicMemberInNonPublicType")
    public void sendRedirect(String location, boolean clearBuffer) throws IOException {
        sendRedirect(location, SC_FOUND, clearBuffer);
    }

    /** Works like the original, except that a relative location stays relative, which every browser accepts. */
    @SuppressWarnings("PMD.PublicMemberInNonPublicType")
    public void sendRedirect(String location, int status, boolean clearBuffer) throws IOException {
        requireOpen();
        byte[] body = clearBuffer ? NO_BODY : takeBody();
        endWith(status, () -> {
            super.setStatus(status);
            super.setHeader("Location", location);
            super.getOutputStream().write(body);
            super.flushBuffer();
        });
        redirectLocation = location;
    }

    private void endWith(int status, Ending newEnding) throws IOException {
        requireOpen();
        if (isReleased()) {
            newEnding.send();
            return;
        }
        takeBody();
        ending = newEnding;
        endingStatus = status;
    }

    /** Sends the end of a response to the server. */
    @FunctionalInterface
    private interface Ending {

        void send() throws IOException;
    }
}
