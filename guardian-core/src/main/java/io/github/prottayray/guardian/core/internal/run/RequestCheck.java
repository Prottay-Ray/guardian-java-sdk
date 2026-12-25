package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.ResolutionPolicy;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/** Checks one request against flows. */
public final class RequestCheck {

    private final Map<String, ?> request;
    private final RunSource runs;
    private final Instant now;
    private final StageMatcher matcher;
    private final StageCheck stageCheck;

    /**
     * Prepares the check.
     *
     * @param request what expressions read as {@code request}
     */
    public RequestCheck(Map<String, ?> request, RunSource runs, Instant now) {
        this.request = request;
        this.runs = runs;
        this.now = now;
        this.matcher = new StageMatcher(Map.of("request", request));
        this.stageCheck = new StageCheck(request, now);
    }

    /** Empty when the request does not belong to the flow. */
    public Optional<FlowResult> check(Flow flow) {
        boolean belongsToFlow = flow.enabled()
                && flow.versions().values().stream()
                        .anyMatch(version -> !matcher.find(version).isEmpty());
        if (!belongsToFlow) {
            return Optional.empty();
        }
        FoundRun found = runs.find(flow.id());
        Run run = found.run();
        if (run == null) {
            return checkWithoutRun(flow, found);
        }
        FlowVersion version = flow.version(run.flowVersionId()).orElse(null);
        if (version == null) {
            return start(flow)
                    .or(() -> Optional.of(FlowResult.unavailable(
                            flow, "version " + run.flowVersionId() + " of its run is not loaded or cannot be used")));
        }
        return checkRun(flow, version, run);
    }

    private Optional<FlowResult> checkRun(Flow flow, FlowVersion version, Run run) {
        StageMatcher.Matches matches = matcher.find(version);
        if (matches.error() != null) {
            return matcherFailed(flow, matches.error());
        }
        List<StageExecution> candidates = candidates(version, run, matches.stages());
        // Evaluated one after another, until one is allowed.
        Optional<FlowResult> allowed = candidates.stream()
                .map(candidate -> stageCheck.check(flow, candidate))
                .filter(result -> result.verdict() == Verdict.ALLOWED)
                .findFirst();
        return allowed.or(() -> start(flow))
                .or(() -> candidates.stream().findFirst().map(candidate -> stageCheck.check(flow, candidate)))
                // Otherwise somebody could keep an old run to use a stage that was just added.
                .or(() -> missingRun(
                        flow,
                        "its run is from the older version " + version.number() + ", which does not have this stage"));
    }

    /** The stages that can follow now, and then the others. A first stage starts a new run when it cannot follow. */
    private static List<StageExecution> candidates(FlowVersion version, Run run, List<Stage> matches) {
        Set<Stage> following = version.stage(run.stageId())
                .map(version::successors)
                .map(Set::copyOf)
                .orElse(Set.of());
        return Stream.concat(
                        matches.stream().filter(following::contains),
                        matches.stream().filter(stage -> !following.contains(stage) && !isFirst(stage)))
                .map(stage -> new StageExecution(version, stage, run, false))
                .toList();
    }

    private Optional<FlowResult> checkWithoutRun(Flow flow, FoundRun found) {
        String hint = found.isCookieMissing() ? crossSiteHint() : "";
        return start(flow).or(() -> missingRun(flow, found.problem() + hint));
    }

    /** Empty when the request is no stage of the version for new runs. Then nothing protects it any more. */
    private Optional<FlowResult> missingRun(Flow flow, String problem) {
        return flow.versionForNewRuns(now).map(matcher::find).stream()
                .flatMap(matches -> matches.stages().stream())
                .findFirst()
                .map(stage -> FlowResult.withoutRun(flow, Verdict.RUN_NOT_FOUND, problem, stage));
    }

    /** Starts a new run when the request is the first stage. */
    private Optional<FlowResult> start(Flow flow) {
        FlowVersion version = flow.versionForNewRuns(now).orElse(null);
        if (version == null) {
            return Optional.empty();
        }
        StageMatcher.Matches matches = matcher.find(version);
        if (matches.error() != null) {
            return matcherFailed(flow, matches.error());
        }
        return matches.stages().stream()
                .filter(RequestCheck::isFirst)
                .findFirst()
                .map(stage -> stageCheck.check(flow, new StageExecution(version, stage, null, false)));
    }

    private static boolean isFirst(Stage stage) {
        return stage.identifier().resolutionPolicy() == ResolutionPolicy.INITIALIZE;
    }

    private static Optional<FlowResult> matcherFailed(Flow flow, ExpressionException error) {
        return flow.enforcementMode() == EnforcementMode.DISABLED
                ? Optional.empty()
                : Optional.of(FlowResult.withoutRun(
                        flow, StageCheck.verdictFor(error), "a request matcher failed. " + error.getMessage(), null));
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
