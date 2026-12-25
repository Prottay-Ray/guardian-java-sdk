package io.github.prottayray.guardian.spring.internal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import org.jspecify.annotations.Nullable;

/**
 * The beginning of a body that was read before the application reads it.
 *
 * @param start has one byte more than the limit when the body is too large
 * @param failure why the body ended too early, or null
 */
record KeptBody(byte[] start, @Nullable IOException failure) {

    private static final int BLOCK = 8192;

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
        } catch (IOException exception) {
            return new KeptBody(start.toByteArray(), exception);
        }
    }

    /** The whole body for the application, which gets the same failure at the same place. */
    InputStream replay(InputStream rest) {
        return new SequenceInputStream(new ByteArrayInputStream(start), failure == null ? rest : new Failing(failure));
    }

    /** Fails like the connection did. */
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
