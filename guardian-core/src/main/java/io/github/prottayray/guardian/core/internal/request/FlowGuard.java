package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.log.Defects;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Moment;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FlowGuard {

    private static final Logger LOG = LoggerFactory.getLogger(FlowGuard.class);

    private final ConfigurationSource source;
    private final StorageSettings settings;
    private final Clock clock;
    private final DecisionListener listener;
    private final LimitedLog log;
    private final Defects defects;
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
        this.defects = new Defects(LOG, log);
    }

    // Empty when the request belongs to no flow, or when there is no configuration yet.
    public Optional<GuardedRequest> check(IncomingRequest request) {
        // Before the flows are read, because a refresh can end in between. Then the time must not be the newer one.
        Instant askedAt = source.askedAt();
        Configuration configuration = source.current().orElse(null);
        if (configuration == null || configuration.flows().isEmpty()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        RunStorage storage = storageFor(configuration);
        List<FlowResult> results = new FlowChecks(
                        request,
                        flowId -> findRun(configuration, storage.cookies(), request, flowId, now),
                        storage.store(),
                        new Moment(now, askedAt),
                        log)
                .check(configuration.flows());
        if (results.isEmpty()) {
            return Optional.empty();
        }
        if (results.stream().anyMatch(FlowResult::canPassWithRefresh)) {
            askForChanges(source::refreshSoon);
        }
        // From here on, the request is known to belong to a flow, and a defect must not let it pass unchecked.
        GuardedRequest guarded =
                new GuardedRequest(new RequestDecision(results), request, storage, clock, new Reports(listener, log));
        guarded.begin();
        return Optional.of(guarded);
    }

    // For a request that came to nobody's check because of a defect. It passes as if it belonged to no flow.
    public void reportUnchecked(Throwable defect) {
        defects.write(
                "A request was not checked and passed, also if it belongs to an enforced flow, because Guardian has a"
                        + " defect",
                defect);
        listener.unchecked();
    }

    // The flows still protect the request without it.
    private void askForChanges(Runnable question) {
        defects.contain("Asking guardian-server for changes failed", question);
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
            askForChanges(() -> source.versionStartedElsewhere(configuration.snapshotId()));
        }
        return found;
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
