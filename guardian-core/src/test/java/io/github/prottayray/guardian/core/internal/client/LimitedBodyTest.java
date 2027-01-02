package io.github.prottayray.guardian.core.internal.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LimitedBodyTest {

    private static final int PART = 1024 * 1024;

    // The server does not have to say how long its answer is.
    @Test
    void whenAnswerDoesNotEnd_thenItIsCancelledAtTheLimit() {
        LimitedBody body = new LimitedBody();
        Connection connection = new Connection();
        body.onSubscribe(connection);
        byte[] part = new byte[PART];
        for (int i = 0; i < LimitedBody.MAX_SIZE / PART; i++) {
            body.onNext(List.of(ByteBuffer.wrap(part)));
        }
        assertThat(connection.isCancelled).isFalse();

        body.onNext(List.of(ByteBuffer.wrap(part, 0, 1)));

        assertThat(connection.isCancelled).isTrue();
        assertThat(body.getBody().toCompletableFuture())
                .isCompletedExceptionally()
                .failsWithin(0, TimeUnit.SECONDS)
                .withThrowableThat()
                .withMessageContaining("the answer has more than 67108864 bytes");
    }

    private static final class Connection implements Flow.Subscription {

        private boolean isCancelled;

        @Override
        public void request(long count) {
            // The test sends the parts itself.
        }

        @Override
        public void cancel() {
            isCancelled = true;
        }
    }
}
