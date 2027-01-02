package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.DecisionLog;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.RunStores;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.InMemoryRedis;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

// Instances of an application that share one Redis, and the time in which they live.
final class World {

    private static final long START = Instant.parse("2026-12-25T12:00:00Z").toEpochMilli();
    private static final KeyRing KEYS = TestKeys.ring("k1");

    final InMemoryRedis redis = new InMemoryRedis(this::milliseconds);
    final TestConfiguration configuration;
    // What flows refused, or would refuse.
    final List<FlowResult> refused = new ArrayList<>();
    // Stages whose handler succeeded, but not for Guardian.
    final List<String> unsaved = new ArrayList<>();

    private final LimitedLog log = new LimitedLog();
    private final LockRenewal renewal = new LockRenewal(log);
    private long passed;

    World(FlowBuilder... flows) {
        configuration = new TestConfiguration(build(flows));
    }

    void publish(FlowBuilder... flows) {
        configuration.publish(build(flows));
    }

    private static SampleFlow[] build(FlowBuilder... flows) {
        return Arrays.stream(flows).map(FlowBuilder::build).toArray(SampleFlow[]::new);
    }

    long milliseconds() {
        return START + passed;
    }

    // The instances renew the locks of their requests meanwhile.
    void waitFor(Duration duration) {
        long end = passed + duration.toMillis();
        while (passed < end) {
            passed = Math.min(end, passed + LockRenewal.INTERVAL.toMillis());
            renewal.renewAll();
        }
    }

    // The instances hang, so they renew nothing.
    void hangFor(Duration duration) {
        passed += duration.toMillis();
    }

    FlowGuard newInstance() {
        return newInstance(Duration.ZERO);
    }

    // It has not heard of the same changes as the others.
    FlowGuard newInstance(TestConfiguration known) {
        return newInstance(known, Duration.ZERO);
    }

    FlowGuard newInstance(Duration clockDifference) {
        return newInstance(configuration, clockDifference);
    }

    // With something in the store that does not work.
    FlowGuard newInstance(UnaryOperator<RunStore> change) {
        RunStores stores = newStores();
        return newInstance(configuration, Duration.ZERO, scope -> change.apply(stores.forScope(scope)));
    }

    private FlowGuard newInstance(TestConfiguration known, Duration clockDifference) {
        return newInstance(known, clockDifference, newStores());
    }

    private FlowGuard newInstance(TestConfiguration known, Duration clockDifference, RunStores stores) {
        InstantSource clock = () -> Instant.ofEpochMilli(milliseconds()).plus(clockDifference);
        return new FlowGuard(
                known,
                new StorageSettings(KEYS, new CookieSettings(null, true, 4_096, 7_168), stores, 16_384),
                new InstanceClock(clock),
                DecisionListener.all(List.of(new DecisionLog(log), new Recorder())),
                log);
    }

    // What each instance has of its own. The rest is in Redis.
    RunStores newStores() {
        PausingScripts scripts =
                new PausingScripts(redis, () -> Duration.ofMillis(passed).toNanos());
        return scope -> new RedisRunStore(scripts, renewal, KEYS, scope);
    }

    static Optional<GuardedRequest> send(FlowGuard instance, Map<String, String> cookies, String stage) {
        return instance.check(new IncomingRequest(
                Map.of("method", "POST", "path", "/" + stage, "body", Map.of()),
                new RequestCookies(Map.copyOf(cookies), 0),
                Caller.notAsked()));
    }

    // Returns the cookies after a successful response.
    static Map<String, String> succeed(GuardedRequest request, Map<String, String> cookies) {
        Map<String, String> changed = new HashMap<>(cookies);
        List<CookieChange> changes = request.complete(200, Map.of());
        for (CookieChange change : changes) {
            if (change.value().isEmpty()) {
                changed.remove(change.name());
            } else {
                changed.put(change.name(), change.value());
            }
        }
        return changed;
    }

    private final class Recorder implements DecisionListener {

        @Override
        public void refused(FlowResult result) {
            refused.add(result);
        }

        @Override
        public void unsaved(Flow flow, StageExecution execution) {
            unsaved.add(execution.stage().name());
        }
    }

    private static final class InstanceClock extends Clock {

        private final InstantSource source;

        InstanceClock(InstantSource source) {
            super();
            this.source = source;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return source.instant();
        }
    }
}
