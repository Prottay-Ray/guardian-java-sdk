package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Checks one request against flows. */
public final class RequestCheck {

    private final Map<String, ?> request;
    private final RunSource runs;
    private final RunStore store;
    private final Instant now;
    private final StageMatcher matcher;
    private final StageLocks locks;
    private final NewRuns newRuns;

    /**
     * Prepares the check.
     *
     * @param request what expressions read as {@code request}
     * @param runs finds the runs in the cookies
     * @param store locks and reads the runs in Redis
     * @param now the time of this instance. For a run in Redis, the time of Redis counts instead
     */
    public RequestCheck(Map<String, ?> request, RunSource runs, RunStore store, Instant now) {
        this.request = request;
        this.runs = runs;
        this.store = store;
        this.now = now;
        this.matcher = new StageMatcher(Map.of("request", request));
        this.locks = new StageLocks(store);
        this.newRuns = new NewRuns(request, matcher, locks, now);
    }

    /**
     * Checks a flow. Empty when the request does not belong to it. A result that can move a run on has its lock, and
     * whoever receives it has to save or release it.
     */
    public Optional<FlowResult> check(Flow flow) {
        boolean belongsToFlow = flow.enabled()
                && flow.versions().values().stream()
                        .anyMatch(version -> !matcher.find(version).isEmpty());
        if (!belongsToFlow) {
            return Optional.empty();
        }
        FoundRun found = runs.find(flow.id());
        if (found.problem() != null) {
            return newRuns.startOr(flow, found.problem() + (found.isCookieMissing() ? crossSiteHint() : ""));
        }
        Run run = found.run();
        RunReference reference = run == null
                ? Objects.requireNonNull(found.reference())
                : new RunReference(run.id(), run.flowVersionId());
        FlowVersion version = flow.version(reference.flowVersionId()).orElse(null);
        if (version == null) {
            return newRuns.start(flow)
                    .or(() -> Optional.of(FlowResult.unavailable(
                            flow,
                            "version " + reference.flowVersionId() + " of its run is not loaded or cannot be used")));
        }
        return checkVersion(flow, version, run, reference);
    }

    private Optional<FlowResult> checkVersion(
            Flow flow, FlowVersion version, @Nullable Run run, RunReference reference) {
        StageMatcher.Matches matches = matcher.find(version);
        if (matches.error() != null) {
            return NewRuns.matcherFailed(flow, matches.error());
        }
        List<Stage> candidates = matches.stages().stream()
                .filter(stage -> !stage.startsRun() || version.hasPredecessor(stage))
                .toList();
        // Otherwise somebody could keep an old run to use a stage that was just added.
        String otherVersion =
                "its run is from the older version " + version.number() + ", in which this request is no later stage";
        if (candidates.isEmpty()) {
            return newRuns.startOr(flow, otherVersion);
        }
        try {
            Optional<FlowResult> result = run == null
                    ? checkInRedis(flow, version, candidates, reference)
                    : checkRun(flow, new StageCandidates(version, run, null), candidates, now);
            return result.isEmpty() ? newRuns.missingRun(flow, otherVersion) : Optional.of(locks.lock(result.get()));
        } catch (RunLockException exception) {
            return exception.verdict() == Verdict.RUN_NOT_FOUND
                    ? newRuns.startOr(flow, String.valueOf(exception.getMessage()))
                    : Optional.of(StageLocks.cannotLock(flow, exception, candidates.get(0)));
        }
    }

    private Optional<FlowResult> checkInRedis(
            Flow flow, FlowVersion version, List<Stage> stages, RunReference reference) throws RunLockException {
        RunLock lock = store.open(flow.id(), reference);
        Optional<FlowResult> result = Optional.empty();
        try {
            StageCandidates candidates = new StageCandidates(version, Objects.requireNonNull(lock.run()), lock);
            result = checkRun(flow, candidates, stages, lock.now());
            return result;
        } finally {
            // Also after a defect, and when the request starts another run instead.
            if (!lock.equals(result.map(FlowResult::lock).orElse(null))) {
                lock.release();
            }
        }
    }

    private Optional<FlowResult> checkRun(Flow flow, StageCandidates candidates, List<Stage> stages, Instant time) {
        StageCheck stageCheck = new StageCheck(request, time);
        List<StageExecution> executions = candidates.inOrder(stages);
        // Evaluated one after another, until one is allowed.
        return executions.stream()
                .map(execution -> stageCheck.check(flow, execution))
                .filter(result -> result.verdict() == Verdict.ALLOWED)
                .findFirst()
                .or(() -> newRuns.firstStage(flow))
                .or(() -> executions.stream().findFirst().map(execution -> stageCheck.check(flow, execution)));
    }

    // Browsers leave out the cookie when a payment page sends the user back with a POST.
    private String crossSiteHint() {
        Object origin = request.get("headers") instanceof Map<?, ?> headers ? headers.get("sec-fetch-site") : null;
        return "cross-site".equals(origin) && "POST".equals(request.get("method"))
                ? ". Another site sent this POST, and browsers leave out the cookie then. Answer it with a redirect"
                        + " (303) to a GET request, and make that one the stage"
                : "";
    }
}
