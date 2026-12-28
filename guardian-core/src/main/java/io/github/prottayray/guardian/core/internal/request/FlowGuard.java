package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Moment;
import io.github.prottayray.guardian.core.internal.run.RequestCheck;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.RunOwners;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Checks requests against the current configuration. */
public final class FlowGuard {

    private static final Logger LOG = LoggerFactory.getLogger(FlowGuard.class);

    private final ConfigurationSource source;
    private final StorageSettings settings;
    private final Clock clock;
    private final DecisionListener listener;
    private final LimitedLog log;
    private volatile @Nullable ScopedStorage lastStorage;

    public FlowGuard(
            ConfigurationSource source,
            StorageSettings settings,
            Clock clock,
            DecisionListener listener,
            LimitedLog log) {
        this.source = source;
        this.settings = settings;
        this.clock = clock;
        this.listener = listener;
        this.log = log;
    }

    /** Checks a request. Empty when it belongs to no flow, or when there is no configuration yet. */
    public Optional<GuardedRequest> check(IncomingRequest request) {
        // Before the flows are read, because a refresh can end in between. Then the time must not be the newer one.
        Instant askedAt = source.askedAt();
        Configuration configuration = source.current().orElse(null);
        if (configuration == null || configuration.flows().isEmpty()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        RunStorage storage = storageFor(configuration);
        RequestCheck check = new RequestCheck(
                request.values(),
                flowId -> findRun(configuration, storage.cookies(), request, flowId, now),
                storage.store(),
                new RunOwners(request.caller(), log),
                new Moment(now, askedAt));
        List<FlowResult> results = new ArrayList<>();
        for (Flow flow : configuration.flows()) {
            check(check, flow).ifPresent(results::add);
        }
        if (results.stream().anyMatch(FlowResult::canPassWithRefresh)) {
            source.refreshSoon();
        }
        return results.isEmpty()
                ? Optional.empty()
                : Optional.of(new GuardedRequest(
                        new RequestDecision(results), request, storage, clock, new Reports(listener, log)));
    }

    private FoundRun findRun(
            Configuration configuration, RunCookies cookies, IncomingRequest request, long flowId, Instant now) {
        FoundRun found = cookies.find(request.cookies(), request.values(), flowId, now);
        UUID versionId = found.flowVersionId();
        if (versionId != null
                && configuration
                        .flow(flowId)
                        .filter(flow -> flow.isWaiting(versionId))
                        .isPresent()) {
            source.versionStartedElsewhere(configuration.snapshotId());
        }
        return found;
    }

    // A defect in Guardian affects only the flow in which it happens, and blocks only when it is enforced.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private Optional<FlowResult> check(RequestCheck check, Flow flow) {
        try {
            return check.check(flow);
        } catch (RuntimeException exception) {
            log.writeDefect(
                    LOG,
                    "Checking a request against flow \"" + flow.name() + "\" (ID " + flow.id() + ") failed",
                    exception);
            return flow.enforcementMode() == EnforcementMode.CONTEXT_ONLY
                    ? Optional.empty()
                    : Optional.of(FlowResult.unavailable(flow, "Guardian has a defect"));
        }
    }

    private RunStorage storageFor(Configuration configuration) {
        KeyScope scope = new KeyScope(configuration.environment().id(), configuration.audienceId());
        ScopedStorage known = lastStorage;
        if (known == null || !known.scope().equals(scope)) {
            known = new ScopedStorage(scope, settings.forScope(scope));
            lastStorage = known;
        }
        return known.storage();
    }

    // Deriving the keys takes longer than a check, and the scope almost never changes.
    private record ScopedStorage(KeyScope scope, RunStorage storage) {}
}
