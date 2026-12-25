package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.RequestCheck;
import io.github.prottayray.guardian.core.internal.run.RequestDecision;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Checks requests against the current configuration. */
public final class FlowGuard {

    private static final Logger LOG = LoggerFactory.getLogger(FlowGuard.class);

    private final ConfigurationSource source;
    private final KeyRing keyRing;
    private final CookieSettings cookieSettings;
    private final Clock clock;
    private volatile @Nullable ScopedCookies lastCookies;

    public FlowGuard(ConfigurationSource source, KeyRing keyRing, CookieSettings cookieSettings, Clock clock) {
        this.source = source;
        this.keyRing = keyRing;
        this.cookieSettings = cookieSettings;
        this.clock = clock;
    }

    /** Checks a request. Empty when it belongs to no flow, or when there is no configuration yet. */
    public Optional<GuardedRequest> check(IncomingRequest request) {
        Configuration configuration = source.current().orElse(null);
        if (configuration == null || configuration.flows().isEmpty()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        RunCookies cookies = cookiesFor(configuration);
        RequestCheck check =
                new RequestCheck(request.values(), flowId -> cookies.find(request.cookies(), flowId, now), now);
        List<FlowResult> results = new ArrayList<>();
        for (Flow flow : configuration.flows()) {
            check(check, flow).ifPresent(results::add);
        }
        if (results.stream().anyMatch(result -> result.verdict() == Verdict.UNAVAILABLE)) {
            source.refreshSoon();
        }
        return results.isEmpty()
                ? Optional.empty()
                : Optional.of(new GuardedRequest(new RequestDecision(results), request, cookies, clock));
    }

    // A defect in Guardian affects only the flow in which it happens, and never one that is not enforced.
    @SuppressWarnings({"IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private static Optional<FlowResult> check(RequestCheck check, Flow flow) {
        try {
            return check.check(flow);
        } catch (RuntimeException exception) {
            LOG.error("Checking a request against flow \"{}\" ({}) failed", flow.name(), flow.id(), exception);
            return flow.enforcementMode() == EnforcementMode.ENFORCE
                    ? Optional.of(FlowResult.unavailable(flow, "Guardian has a defect"))
                    : Optional.empty();
        }
    }

    private RunCookies cookiesFor(Configuration configuration) {
        KeyScope scope = new KeyScope(configuration.environment().id(), configuration.audienceId());
        ScopedCookies known = lastCookies;
        if (known == null || !known.scope().equals(scope)) {
            known = new ScopedCookies(scope, new RunCookies(cookieSettings, keyRing, scope));
            lastCookies = known;
        }
        return known.cookies();
    }

    // Deriving the keys takes longer than a check, and the scope almost never changes.
    private record ScopedCookies(KeyScope scope, RunCookies cookies) {}
}
