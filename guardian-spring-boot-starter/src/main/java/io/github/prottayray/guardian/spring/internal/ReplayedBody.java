package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import java.io.IOException;
import java.io.InputStream;

/** A body whose beginning was already read. The application gets all of it. */
final class ReplayedBody extends ServletInputStream {

    private final InputStream body;
    private boolean finished;

    ReplayedBody(InputStream body) {
        super();
        this.body = body;
    }

    @Override
    public int read() throws IOException {
        int next = body.read();
        finished = next < 0;
        return next;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        int count = body.read(target, offset, length);
        finished = count < 0;
        return count;
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    /** Always true, because a read waits when there is nothing yet. */
    @Override
    public boolean isReady() {
        return true;
    }

    @Override
    public void setReadListener(ReadListener listener) {
        try {
            while (!finished) {
                listener.onDataAvailable();
            }
            listener.onAllDataRead();
        } catch (IOException exception) {
            listener.onError(exception);
        }
    }

    @Override
    public void close() throws IOException {
        body.close();
    }
}
