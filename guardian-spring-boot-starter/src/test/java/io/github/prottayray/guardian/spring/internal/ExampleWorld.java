package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.key.InvalidKeyException;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.key.MasterKey;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.fixture.InMemoryRedis;
import io.github.prottayray.guardian.spring.TestApplication;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** One flow of the application, the time in which it lives, and what was heard about the last request. */
final class ExampleWorld implements ConfigurationSource, DecisionListener {

    private static final int BIG_ENOUGH = 100_000;
    private static final CookieSettings COOKIES = new CookieSettings(null, false, BIG_ENOUGH, BIG_ENOUGH);

    /** The outcome of the last request, in the words of the file. */
    final Map<String, Object> outcome = new LinkedHashMap<>();

    private final LimitedLog log = new LimitedLog();
    private final KeyRing keys = randomKeys();
    private final RedisStores stores = RedisStores.in(new InMemoryRedis(() -> now().toEpochMilli()), keys, log);
    private final InstantSource clock = this::now;
    final FlowGuard guard = new FlowGuard(
            this, new StorageSettings(keys, COOKIES, stores, BIG_ENOUGH), clock.withZone(ZoneOffset.UTC), this, log);
    private ConfigurationSource all;
    private Instant now = Instant.parse("2026-12-25T12:00:00Z");
    private long flowId;

    private static KeyRing randomKeys() {
        try {
            return new KeyRing(Map.of("k1", MasterKey.parse(TestApplication.randomKey())), "k1");
        } catch (InvalidKeyException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Takes the flows of the application, but only one of them at a time. */
    void use(ConfigurationSource flows, long onlyFlowId) {
        all = flows;
        flowId = onlyFlowId;
    }

    void waitFor(long milliseconds) {
        now = now.plusMillis(milliseconds);
    }

    private Instant now() {
        return now;
    }

    @Override
    public Optional<Configuration> current() {
        return all.current()
                .map(configuration -> new Configuration(
                        configuration.snapshotId(),
                        configuration.environment(),
                        null,
                        configuration.flow(flowId).stream().toList(),
                        List.of(),
                        List.of()));
    }

    @Override
    public Instant askedAt() {
        return Instant.MAX;
    }

    @Override
    public void versionStartedElsewhere(String snapshotId) {
        throw new AssertionError("No version waits");
    }

    @Override
    public void refreshSoon() {
        throw new AssertionError("Everything is loaded");
    }

    @Override
    public void refused(FlowResult result) {
        hear("BLOCKED", result.stage(), result.problem().rule());
    }

    @Override
    public void handled(Flow flow, StageExecution execution, Rule failed) {
        hear(failed == null ? "DONE" : "NOT_DONE", execution.stage(), failed);
    }

    private void hear(String what, NamedStage stage, Rule rule) {
        outcome.put("outcome", what);
        outcome.put("stageKey", stage == null ? null : stage.name());
        outcome.put("rule", rule == null ? null : rule.name());
    }

    /** The run that the browser has now, or null. */
    Map<String, Object> run(Map<String, String> browser) throws RunLockException {
        FoundRun found = cookies().find(new RequestCookies(browser, 0), Map.of(), flowId, now);
        Run run = found.run();
        if (found.reference() != null) {
            try {
                RunLock lock = stores.forScope(scope()).open(flowId, found.reference(), stored -> null);
                run = lock.run();
                lock.release();
            } catch (RunLockException exception) {
                return null;
            }
        }
        return run == null ? null : describe(run);
    }

    private Map<String, Object> describe(Run run) {
        // The time of Redis goes on by some milliseconds while a request is handled.
        long left = Duration.between(now, run.endsAt()).plusMillis(500).toSeconds();
        return Map.of(
                "stageKey", version().stage(run.stageKey()).orElseThrow().name(),
                "stageCount", run.stageCount(),
                "storagePolicy", run.isServerSide() ? "SERVER" : "CLIENT",
                "expiresAfterMs", Duration.ofSeconds(left).toMillis(),
                "context", run.context());
    }

    /** Starts a run after a stage. */
    CookieChange startAfter(String stageName, Map<String, Object> context) throws RunLockException {
        Stage stage = version().stages().stream()
                .filter(candidate -> candidate.name().equals(stageName))
                .findFirst()
                .orElseThrow();
        if ("CLIENT".equals(stage.state().storagePolicy().name())) {
            Run run = StageExecution.first(version(), stage, null)
                    .succeed(context, now)
                    .orElseThrow();
            return cookies().set(flowId, run, now);
        }
        RunLock lock = stores.forScope(scope()).start(flowId);
        StageExecution execution = StageExecution.first(version(), stage, null).with(lock);
        Run run = execution.succeed(context, now).orElseThrow();
        lock.save(run, true, execution.indexChange(run, log));
        return cookies().refer(flowId, run, now, run.endsAt());
    }

    private FlowVersion version() {
        return current().orElseThrow().flows().get(0).versionForNewRuns().orElseThrow();
    }

    private KeyScope scope() {
        return new KeyScope(current().orElseThrow().environment().id(), null);
    }

    private RunCookies cookies() {
        return new RunCookies(COOKIES, keys, scope());
    }
}
