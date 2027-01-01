package io.github.prottayray.guardian.spring.internal;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import org.jspecify.annotations.Nullable;

/*
 * Still works after the response was reset, as the writer of a server does. Wrappers of the response, such as the one
 * of Spring, get it only once.
 */
final class HeldWriter extends PrintWriter {

    private final Encoder encoder;

    HeldWriter(Encoder encoder) {
        super(new EncodedText(encoder));
        this.encoder = encoder;
    }

    // The next text can have another encoding.
    void restart() {
        out = new EncodedText(encoder);
        clearError();
    }

    @FunctionalInterface
    interface Encoder {

        // Uses the encoding that the response has now.
        Writer open() throws IOException;
    }

    private static final class EncodedText extends Writer {

        private final Encoder encoder;
        private @Nullable Writer target;

        EncodedText(Encoder encoder) {
            super();
            this.encoder = encoder;
        }

        @Override
        public void write(char[] text, int offset, int length) throws IOException {
            if (target == null) {
                target = encoder.open();
            }
            target.write(text, offset, length);
        }

        @Override
        public void flush() throws IOException {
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
    }
}
