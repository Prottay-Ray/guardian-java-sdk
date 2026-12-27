package io.github.prottayray.guardian.core.internal.run;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.FlowVersion;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Checks a request with the run that the client sent, or to which it refers. */
record SentRunCheck(
        StageMatcher matcher, RunStore store, StageLocks locks, RunCheck runCheck, RunLookup lookup, Moment moment) {

    Optional<FlowResult> check(Flow flow, FoundRun found) {
        Run run = found.run();
        RunReference reference = run == null
                ? Objects.requireNonNull(found.reference())
                : new RunReference(run.id(), run.flowVersionId());
        FlowVersion version = flow.version(reference.flowVersionId()).orElse(null);
        StageMatcher.Matches matches =
                version == null ? new StageMatcher.Matches(List.of(), null) : matcher.find(version);
        if (matches.error() != null) {
            return NewRuns.matcherFailed(flow, matches.error()).map(result -> result.ofVersion(version.number()));
        }
        List<Stage> candidates = matches.stages().stream()
                .filter(stage -> stage.findsRunFromClient() || stage.startsRun() && version.hasPredecessor(stage))
                .toList();
        if (version != null && !candidates.isEmpty()) {
            return checkCandidates(flow, version, candidates, found);
        }
        if (lookup.isNeeded(flow, found)) {
            return lookup.check(flow, false);
        }
        return version == null
                ? withoutVersion(flow, reference, Objects.requireNonNull(found.startedAt()))
                : runCheck.newRuns().start(flow).or(() -> runCheck.newRuns().unfitRun(flow, otherVersion(version)));
    }

    private Optional<FlowResult> withoutVersion(Flow flow, RunReference reference, Instant startedAt) {
        String name = "version " + reference.flowVersionId() + " of its run ";
        UUID versionId = reference.flowVersionId();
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
