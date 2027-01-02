package io.github.prottayray.guardian.spring.internal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import org.jspecify.annotations.Nullable;

/*
 * The beginning of a body that was read before the application reads it. It has one byte more than the limit when the
 * body is too large. The failure says why the body ended too early. Whatever it is, what was read is not lost.
 */
record KeptBody(byte[] start, @Nullable Throwable failure) {

    private static final int BLOCK = 8192;

    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    static KeptBody read(InputStream body, int limit) {
        ByteArrayOutputStream start = new ByteArrayOutputStream();
        byte[] block = new byte[BLOCK];
        try {
            while (start.size() <= limit) {
                int count = body.read(block, 0, Math.min(block.length, limit + 1 - start.size()));
                if (count < 0) {
                    break;
                }
                start.write(block, 0, count);
            }
            return new KeptBody(start.toByteArray(), null);
        } catch (IOException | RuntimeException | LinkageError | StackOverflowError exception) {
            return new KeptBody(start.toByteArray(), exception);
        }
    }

    // The application gets the same failure of the connection at the same place. After any other, it reads on itself.
    InputStream replay(InputStream rest) {
        return new SequenceInputStream(
                new ByteArrayInputStream(start), failure instanceof IOException broken ? new Failing(broken) : rest);
    }

    private static final class Failing extends InputStream {

        private final IOException failure;

        Failing(IOException failure) {
            super();
            this.failure = failure;
        }

        @Override
        public int read() throws IOException {
            throw failure;
        }

        // The original catches the exception of a later byte.
        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            throw failure;
        }
    }
}
