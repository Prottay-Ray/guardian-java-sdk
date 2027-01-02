package io.github.prottayray.guardian.spring.internal.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisURI;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class RedisConnectorTest {

    private static final Duration SHORT = Duration.ofMillis(100);

    // Nothing else would connect again.
    @Test
    void whenConnectingHasDefect_thenGuardianTriesAgain() throws InterruptedException {
        BrokenAddress address = new BrokenAddress();
        try (RedisConnector connector = new RedisConnector(new RedisSettings(address, null, SHORT, SHORT))) {
            address.isBroken = true;

            connector.connect();

            assertThat(connector.isConnected()).isFalse();
            assertThat(address.attempts.await(30, TimeUnit.SECONDS)).isTrue();
        }
    }

    // As with a version of Lettuce that does not fit.
    private static final class BrokenAddress extends RedisURI {

        private static final long serialVersionUID = 1;

        private final transient CountDownLatch attempts = new CountDownLatch(3);
        private volatile boolean isBroken;

        BrokenAddress() {
            super("127.0.0.1", 1, SHORT);
        }

        @Override
        public String getHost() {
            // For the log it still works.
            if (isBroken
                    && StackWalker.getInstance()
                            .walk(frames -> frames.anyMatch(
                                    frame -> frame.getMethodName().startsWith("connect")
                                            && frame.getClassName().endsWith("RedisClient")))) {
                attempts.countDown();
                throw new NoSuchMethodError("This is a defect");
            }
            return super.getHost();
        }
    }
}
