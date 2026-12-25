package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;

/**
 * Holds a response back until the runs of the request moved on, because cookies have to be sent before the body. A
 * response that gets too large is sent earlier.
 */
// The Servlet API decides how many methods there are.
@SuppressWarnings("PMD.TooManyMethods")
final class HeldResponse extends DeferredEndResponse implements HeldOutput.Release {

    // Their parts matter as soon as they are there, and there may be no end.
    private static final List<String> STREAMS =
            List.of(MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.APPLICATION_NDJSON_VALUE);

    private final HeldOutput output;
    private final BiConsumer<HeldResponse, Boolean> beforeSending;
    private final Runnable whenAbandoned;
    // The request thread and an asynchronous one can both come to the end.
    private final AtomicBoolean finished = new AtomicBoolean();
    private @Nullable PrintWriter writer;
    private boolean released;

    /**
     * Holds a response.
     *
     * @param beforeSending sets cookies while this is still possible. The flag says whether the body is complete
     * @param whenAbandoned runs instead when the application fails
     */
    HeldResponse(
            HttpServletResponse response,
            int limit,
            BiConsumer<HeldResponse, Boolean> beforeSending,
            Runnable whenAbandoned) {
        super(response);
        this.output = new HeldOutput(limit, this);
        this.beforeSending = beforeSending;
        this.whenAbandoned = whenAbandoned;
    }

    /** Sends everything. Calling it again has no effect. */
    void finish() throws IOException {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        flushWriter();
        if (!released) {
            release(true);
        }
        sendEnding();
    }

    /** Drops everything, because the application failed. Has no effect after {@link #finish}. */
    void abandon() {
        if (finished.compareAndSet(false, true)) {
            whenAbandoned.run();
        }
    }

    /** Sends what there is, because it is too large to be held. */
    @Override
    public void now() throws IOException {
        release(false);
    }

    @Override
    public boolean isUrgent() {
        String type = getContentType();
        return !finished.get() && type != null && STREAMS.stream().anyMatch(type::startsWith);
    }

    private void release(boolean isComplete) throws IOException {
        released = true;
        beforeSending.accept(this, isComplete);
        if (!isComplete || !output.isEmpty()) {
            output.releaseTo(super.getOutputStream());
        }
    }

    @Override
    boolean isReleased() {
        return released;
    }

    /** What the application wrote so far. */
    byte[] body() {
        return output.toByteArray();
    }

    @Override
    byte[] takeBody() {
        flushWriter();
        byte[] body = output.toByteArray();
        output.discard();
        return body;
    }

    private void flushWriter() {
        if (writer != null) {
            writer.flush();
        }
    }

    @Override
    public ServletOutputStream getOutputStream() {
        return output;
    }

    @Override
    public PrintWriter getWriter() throws IOException {
        if (writer == null) {
            // A server adds the encoding to the content type as soon as somebody writes text.
            String encoding = getCharacterEncoding();
            setCharacterEncoding(encoding);
            writer = new PrintWriter(new OutputStreamWriter(output, encoding));
        }
        return writer;
    }

    @Override
    public void flushBuffer() throws IOException {
        flushWriter();
        output.flush();
        if (released) {
            super.flushBuffer();
        }
    }

    @Override
    public void resetBuffer() {
        takeBody();
        if (released) {
            super.resetBuffer();
        }
    }

    // The next writer can have another encoding.
    @SuppressWarnings("PMD.NullAssignment")
    @Override
    public void reset() {
        requireOpen();
        resetBuffer();
        super.reset();
        writer = null;
    }
}
