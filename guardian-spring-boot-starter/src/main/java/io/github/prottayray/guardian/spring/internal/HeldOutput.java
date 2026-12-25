package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.jspecify.annotations.Nullable;

/** Keeps a body in memory until it is released or gets too large. From then on, it passes everything on. */
final class HeldOutput extends ServletOutputStream {

    private final ByteArrayOutputStream held = new ByteArrayOutputStream();
    private final int limit;
    private final Release release;
    private @Nullable ServletOutputStream target;

    HeldOutput(int limit, Release release) {
        super();
        this.limit = limit;
        this.release = release;
    }

    /** What the body has so far. */
    byte[] toByteArray() {
        return held.toByteArray();
    }

    boolean isEmpty() {
        return held.size() == 0;
    }

    void discard() {
        held.reset();
    }

    /** Sends what was held. */
    void releaseTo(ServletOutputStream output) throws IOException {
        target = output;
        held.writeTo(output);
        held.reset();
    }

    @Override
    public void write(int value) throws IOException {
        write(new byte[] {(byte) value}, 0, 1);
    }

    @Override
    public void write(byte[] source, int offset, int length) throws IOException {
        if (target == null && held.size() + length > limit) {
            release.now();
        }
        if (target == null) {
            held.write(source, offset, length);
        } else {
            target.write(source, offset, length);
        }
    }

    /** Ignored while the body is held, because sending it would also send the headers. Events cannot wait. */
    @Override
    public void flush() throws IOException {
        if (target == null && release.isUrgent()) {
            release.now();
        }
        if (target != null) {
            target.flush();
        }
    }

    @Override
    public void close() throws IOException {
        if (target != null) {
            target.close();
        }
    }

    @Override
    public boolean isReady() {
        return target == null || target.isReady();
    }

    @Override
    public void setWriteListener(WriteListener listener) {
        try {
            if (target == null) {
                release.now();
            }
            target.setWriteListener(listener);
        } catch (IOException exception) {
            listener.onError(exception);
        }
    }

    /** Ends holding the body, and calls {@link #releaseTo}. */
    interface Release {

        void now() throws IOException;

        /** Whether the client waits for the parts of the body. */
        boolean isUrgent();
    }
}
