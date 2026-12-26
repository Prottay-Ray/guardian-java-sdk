package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.ContextSize;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Starts and reads runs in the same way and in the same places as the requests of the application. */
final class UserRuns {

    private final UserFlows flows;
    private final StorageSettings storage;
    private final LimitedLog log;
    private final InstantSource time;

    UserRuns(UserFlows flows, StorageSettings storage, LimitedLog log, InstantSource time) {
        this.flows = flows;
        this.storage = storage;
        this.log = log;
        this.time = time;
    }

    /** What the names of all cookies of Guardian start with. The ID of the flow follows. */
    String cookiePrefix() {
        return storage.cookies().namePrefix();
    }

    /** Starts a run that is after a stage, and returns its cookie. */
    CookieChange start(Flow flow, Stage stage, Map<String, Object> values) {
        StageExecution execution = StageExecution.first(flows.version(flow), stage, null);
        if (stage.isStoredIn(StoragePolicy.CLIENT)) {
            Run run = repeated(execution, values, time.instant());
            requireFits(flow, stage, run);
            return cookies().set(flow.id(), run, time.instant());
        }
        try {
            return startInRedis(flow, execution, values);
        } catch (RunLockException exception) {
            throw new IllegalStateException("The run cannot be started", exception);
        }
    }

    private CookieChange startInRedis(Flow flow, StageExecution execution, Map<String, Object> values)
            throws RunLockException {
        RunLock lock = storage.stores().forScope(flows.scope()).start(flow.id());
        try {
            StageExecution locked = execution.with(lock);
            Run run = repeated(locked, values, lock.now());
            requireFits(flow, execution.stage(), run);
            lock.save(run, execution.version().usesBothStorages(), locked.indexChange(run, log));
            RunReference reference = new RunReference(run.id(), run.flowVersionId());
            return cookies().refer(flow.id(), reference, time.instant(), locked.referenceEndsAt(run));
        } finally {
            // Has no effect after saving.
            lock.release();
        }
    }

    /** The next stage can only follow when this one was done often enough. */
    private static Run repeated(StageExecution execution, Map<String, Object> values, Instant now) {
        Run run = execution.succeed(values, now).orElseThrow();
        return new Run(
                run.id(),
                run.flowVersionId(),
                run.stageKey(),
                execution.stage().validator().repeatMin(),
                run.visit(),
                run.deviated(),
                run.startedAt(),
                run.lastTransitionAt(),
                run.expiresAt(),
                run.clientStayEndsAt(),
                run.owner(),
                run.context());
    }

    private void requireFits(Flow flow, Stage stage, Run run) {
        new ContextSize(cookies(), storage.maxServerSideContext())
                .requireFits(flow.id(), run, "stage \"" + stage.name() + "\"");
    }

    /** The run that a browser with these cookies has, or null. */
    @Nullable Run find(Flow flow, Map<String, String> browser) {
        FoundRun found = cookies().find(new RequestCookies(browser, 0), Map.of(), flow.id(), time.instant());
        return found.reference() == null ? found.run() : findInRedis(flow, found.reference());
    }

    /** What an assertion needs to know about a browser with these cookies. */
    RunState stateOf(Flow flow, Map<String, String> browser, String hint) {
        FlowVersion version = flows.version(flow);
        Map<Boolean, List<String>> stages = version.stages().stream()
                .collect(Collectors.partitioningBy(
                        stage -> stage.state() == null, Collectors.mapping(Stage::name, Collectors.toList())));
        Run run = find(flow, browser);
        return new RunState(
                flow.name(),
                stages.get(false),
                stages.get(true),
                run == null ? null : version.stage(run.stageKey()).orElseThrow().name(),
                run == null ? Map.of() : run.context(),
                hint);
    }

    private @Nullable Run findInRedis(Flow flow, RunReference reference) {
        try {
            RunLock lock = storage.stores().forScope(flows.scope()).open(flow.id(), reference, run -> null);
            lock.release();
            return lock.run();
        } catch (RunLockException exception) {
            if (exception.verdict() == Verdict.BUSY) {
                throw new IllegalStateException(
                        "A request of this user is still being handled. Wait until it is done", exception);
            }
            return null;
        }
    }

    private RunCookies cookies() {
        return new RunCookies(storage.cookies(), storage.keyRing(), flows.scope());
    }
}
