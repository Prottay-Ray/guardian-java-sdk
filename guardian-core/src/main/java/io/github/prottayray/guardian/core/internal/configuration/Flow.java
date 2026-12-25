package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** A flow with its current setting and every version that a run can have. */
public final class Flow {

    private final long id;
    private final String name;
    private final boolean enabled;
    private final EnforcementMode enforcementMode;
    private final Map<Long, FlowVersion> versions;
    private final VersionsForNewRuns versionsForNewRuns;

    Flow(FlowSetting setting, Map<Long, FlowVersion> versions, VersionsForNewRuns versionsForNewRuns) {
        this.id = setting.flowId();
        this.name = setting.flowName();
        this.enabled = setting.enabled();
        this.enforcementMode = setting.enforcementMode();
        this.versions = Map.copyOf(versions);
        this.versionsForNewRuns = versionsForNewRuns;
    }

    public long id() {
        return id;
    }

    public String name() {
        return name;
    }

    public boolean enabled() {
        return enabled;
    }

    public EnforcementMode enforcementMode() {
        return enforcementMode;
    }

    /** The version of a run that is in progress. Empty when it is not loaded yet or cannot be used. */
    public Optional<FlowVersion> version(long versionId) {
        return Optional.ofNullable(versions.get(versionId));
    }

    /**
     * The version for a run that starts now. Empty when the flow is not in effect yet, when its version no longer
     * involves this service, or when no version of it can be used.
     */
    public Optional<FlowVersion> versionForNewRuns(Instant now) {
        return versionsForNewRuns.at(now);
    }
}
