package io.github.prottayray.guardian.core.internal.request;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Somebody sends the same request again and again, and tries to fill the disk with the log. */
class FloodTest {

    private static final int REQUESTS = 100;

    private final Logger logger = (Logger) LoggerFactory.getLogger("io.github.prottayray.guardian");
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private final LimitedLog log = new LimitedLog();

    @BeforeEach
    void readLog() {
        lines.start();
        logger.addAppender(lines);
    }

    @AfterEach
    void stopReadingLog() {
        logger.detachAppender(lines);
        log.close();
    }

    @Test
    void whenResponseCheckFails_thenLogStaysShort() {
        FlowGuard guard = guard(
                4_096,
                flow(1).stage("book", "responseValidator", "response.body.x.y == 1")
                        .stage("pay"));

        flood(i -> send(guard, Map.of()).complete(200, Map.of("body", Map.of())));

        assertLimited("The response check failed");
    }

    @Test
    void whenValuesOfAnySizeDoNotFit_thenLogStaysShort() {
        FlowGuard guard = guard(4_096, flow(1).mode("MONITOR").stage("book").stage("pay"));

        flood(i -> send(guard, Map.of()).context().put("text", "x".repeat(5_000 + i)));

        assertLimited("A value was left out");
    }

    @Test
    void whenValueHasAnotherType_thenLogStaysShort() {
        FlowGuard guard = guard(4_096, flow(1).mode("MONITOR").stage("book").stage("pay"));

        flood(i -> {
            RequestContext context = send(guard, Map.of()).context();
            context.put("id", i);
            context.get("id", String.class);
        });

        assertLimited("which is not enforced");
    }

    @Test
    void whenCookiesDoNotFit_thenLogStaysShort() {
        FlowGuard guard = guard(10, flow(1).stage("book").stage("pay"));

        flood(i -> {
            GuardedRequest request = send(guard, Map.of());
            request.context().put("text", "x".repeat(i));
            request.complete(200, Map.of());
        });

        assertLimited("The cookie __Host-guardian-1");
    }

    /** The client chooses the names of the cookies that it sends. */
    @Test
    void whenClientInventsCookies_thenLogStaysShort() {
        FlowGuard guard = guard(1_000, flow(1).stage("book").stage("pay"));

        flood(i -> send(guard, Map.of("__Host-guardian-x" + i, "x".repeat(990))).complete(200, Map.of()));

        assertLimited("Removed ");
    }

    private void flood(IntConsumer request) {
        for (int i = 0; i < REQUESTS; i++) {
            request.accept(i);
        }
    }

    private void assertLimited(String begin) {
        assertThat(messages())
                .hasSize(LimitedLog.LINES_PER_MINUTE)
                .allSatisfy(line -> assertThat(line).contains(begin));
        log.summarize();
        assertThat(messages())
                .hasSize(LimitedLog.LINES_PER_MINUTE + 1)
                .last()
                .asString()
                .startsWith("95 more times in the last minute: ")
                .contains(begin);
    }

    private List<String> messages() {
        return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private FlowGuard guard(int cookieSize, FlowBuilder flow) {
        return new FlowGuard(
                new TestConfiguration(flow.build()),
                new StorageSettings(
                        TestKeys.ring("k1"),
                        new CookieSettings(null, true, cookieSize, 7_168),
                        RedisStores.none(),
                        16_384),
                Clock.systemUTC(),
                new DecisionListener() {},
                log);
    }

    private static GuardedRequest send(FlowGuard guard, Map<String, String> cookies) {
        return guard.check(new IncomingRequest(
                        Map.of("method", "POST", "path", "/book", "body", Map.of()),
                        new RequestCookies(new HashMap<>(cookies), 0),
                        Caller.notAsked()))
                .orElseThrow();
    }
}
