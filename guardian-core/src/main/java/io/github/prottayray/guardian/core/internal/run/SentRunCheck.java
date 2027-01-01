package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

final class SentRunCheck {

    private final StageMatcher matcher;
    private final RunStore store;
    private final StageLocks locks;
    private final RunCheck runCheck;
    private final RunLookup lookup;
    private final Moment moment;

    SentRunCheck(StageMatcher matcher, RunStore store, RunCheck runCheck, RunLookup lookup, Moment moment) {
        this.matcher = matcher;
        this.store = store;
        this.locks = new StageLocks(store);
        this.runCheck = runCheck;
        this.lookup = lookup;
        this.moment = moment;
    }

    Optional<FlowResult> check(Flow flow, FoundRun found) {
        FlowVersion version = Optional.ofNullable(found.flowVersionId())
                .flatMap(flow::version)
                .orElse(null);
        if (version == null) {
            return lookup.isNeeded(flow, found) ? lookup.check(flow, false) : withoutVersion(flow, found);
        }
        StageMatcher.Matches matches = matcher.find(version);
        if (matches.error() != null) {
            return MatcherFailure.refuse(flow, matches.error()).map(result -> result.ofVersion(version.number()));
        }
        List<Stage> candidates = matches.stages().stream()
                .filter(stage -> stage.findsRunFromClient() || stage.startsRun() && version.hasPredecessor(stage))
                .toList();
        if (!candidates.isEmpty()) {
            return checkCandidates(flow, version, candidates, found);
        }
        if (lookup.isNeeded(flow, found)) {
            return lookup.check(flow, false);
        }
        return runCheck.newRuns().start(flow).or(() -> runCheck.newRuns().unfitRun(flow, otherVersion(version)));
    }

    private Optional<FlowResult> withoutVersion(Flow flow, FoundRun found) {
        // Only a request without any run has neither of them, and it does not come here.
        UUID versionId = Objects.requireNonNull(found.flowVersionId());
        Instant startedAt = Objects.requireNonNull(found.startedAt());
        String name = "version " + versionId + " of its run ";
        boolean isMissing = !flow.isDelivered(versionId) && moment.knowsVersionsOf(startedAt);
        if (isMissing || flow.isWithoutStageHere(versionId)) {
            // For example after somebody restored an older database of guardian-server.
            return runCheck.newRuns().startOr(flow, new Problem(Rule.RUN, name + "does not exist here"));
        }
        Long unusable = flow.unusableVersions().get(versionId);
        return runCheck.newRuns()
                .start(flow)
                .or(() -> Optional.of(
                        unusable == null
                                ? FlowResult.unavailable(flow, name + "is not loaded yet")
                                : FlowResult.unusable(flow, unusable)));
    }

    private Optional<FlowResult> checkCandidates(
            Flow flow, FlowVersion version, List<Stage> candidates, FoundRun found) {
        Run run = found.run();
        try {
            Optional<FlowResult> result;
            if (run == null) {
                RunLock lock = store.open(
                        flow.id(),
                        Objects.requireNonNull(found.reference()),
                        stored -> runCheck.owners().problemWith(flow, stored, false));
                StageCandidates locked = runCheck.candidates(version, Objects.requireNonNull(lock.run()), lock, false);
                result = runCheck.checkLocked(flow, locked, candidates, lock);
            } else {
                result = runCheck.check(flow, runCheck.candidates(version, run, null, false), candidates, moment.now());
            }
            return result.isEmpty()
                    ? runCheck.newRuns().unfitRun(flow, otherVersion(version))
                    : Optional.of(locks.lock(result.get()));
        } catch (RunLockException exception) {
            return runCheck.newRuns()
                    .insteadOf(flow, exception, candidates.get(0))
                    .map(result -> result.ofVersion(version.number()));
        }
    }

    // Otherwise somebody could keep an old run to use a stage that was just added.
    private static Problem otherVersion(FlowVersion version) {
        return new Problem(
                Rule.RUN, "its run is from version " + version.number() + ", in which this request is no later stage");
    }
}
