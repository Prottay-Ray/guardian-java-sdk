package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException.Problem;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

/** Lets expressions read the body before the application does, and the held response end with an async context. */
final class GuardedServletRequest extends HttpServletRequestWrapper {

    private final int bodyLimit;
    // The beginning of the body, with one byte more than the limit when it is too large.
    private byte @Nullable [] start;
    private @Nullable ServletInputStream stream;
    private @Nullable BufferedReader reader;
    private @Nullable HeldResponse response;
    private long nanosecondsOfReading;

    GuardedServletRequest(HttpServletRequest request, int bodyLimit) {
        super(request);
        this.bodyLimit = bodyLimit;
    }

    /**
     * Reads the body for an expression.
     *
     * @throws UnreadableValueException when it is too large, or when the connection breaks
     */
    byte[] readBody() {
        if (getContentLengthLong() > bodyLimit) {
            throw new UnreadableValueException(Problem.TOO_LARGE);
        }
        if (start == null) {
            long begin = System.nanoTime();
            try {
                start = super.getInputStream().readNBytes(bodyLimit + 1);
            } catch (IOException exception) {
                start = new byte[0];
                throw new UnreadableValueException(Problem.INVALID, exception);
            } finally {
                nanosecondsOfReading = System.nanoTime() - begin;
            }
        }
        if (start.length > bodyLimit) {
            throw new UnreadableValueException(Problem.TOO_LARGE);
        }
        return start.clone();
    }

    /** How long the client took to send the body. The application would have waited for it too. */
    long nanosecondsOfReading() {
        return nanosecondsOfReading;
    }

    boolean isBodyRead() {
        return start != null;
    }

    void hold(HeldResponse heldResponse) {
        response = heldResponse;
    }

    @Override
    public ServletInputStream getInputStream() throws IOException {
        if (start == null) {
            return super.getInputStream();
        }
        if (stream == null) {
            stream = new ReplayedBody(new SequenceInputStream(new ByteArrayInputStream(start), super.getInputStream()));
        }
        return stream;
    }

    @Override
    public BufferedReader getReader() throws IOException {
        if (start == null) {
            return super.getReader();
        }
        if (reader == null) {
            String encoding = getCharacterEncoding();
            reader = new BufferedReader(new InputStreamReader(
                    getInputStream(), encoding == null ? StandardCharsets.ISO_8859_1.name() : encoding));
        }
        return reader;
    }

    @Override
    public AsyncContext startAsync() {
        return response == null ? super.startAsync() : startAsync(this, response);
    }

    @Override
    public AsyncContext startAsync(ServletRequest asyncRequest, ServletResponse asyncResponse) {
        AsyncContext context = super.startAsync(asyncRequest, asyncResponse);
        if (response == null) {
            return context;
        }
        // For a request that ends in another way, such as a timeout.
        context.addListener(new AbandonedAsync(response));
        return new HeldAsyncContext(context, response);
    }

    // A server throws an exception when the request is not asynchronous, but MockMvc expects null then.
    @Override
    public @Nullable AsyncContext getAsyncContext() {
        AsyncContext context = super.getAsyncContext();
        return response == null || context == null ? context : new HeldAsyncContext(context, response);
    }
}
