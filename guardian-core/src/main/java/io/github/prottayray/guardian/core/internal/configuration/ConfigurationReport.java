package io.github.prottayray.guardian.core.internal.configuration;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** Writes what is new in a configuration to the log. A lasting problem is reported once. */
final class ConfigurationReport {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationReport.class);
    private static final Duration ACCEPTED_CLOCK_DIFFERENCE = Duration.ofSeconds(5);

    private final boolean hasServerSideStorage;
    private final MonitoredFlowsReport monitoredFlows;
    private @Nullable String lastSnapshotId;
    private @Nullable Environment environment;
    private List<UnusableVersion> unusableVersions = List.of();
    private List<UnreadableSetting> unreadableSettings = List.of();
    private List<String> withoutStorage = List.of();
    private List<String> waitingWithoutStorage = List.of();
    private boolean clockDiffers;

    ConfigurationReport(boolean hasServerSideStorage, Set<Long> monitoredFlows) {
        this.hasServerSideStorage = hasServerSideStorage;
        this.monitoredFlows = new MonitoredFlowsReport(monitoredFlows);
    }

    void report(Configuration configuration) {
        if (!configuration.snapshotId().equals(lastSnapshotId)) {
            int flows = configuration.flows().size();
            LOG.info(
                    "Loaded Guardian configuration {} for environment {} with {} {}",
                    configuration.snapshotId(),
                    configuration.environment().name(),
                    flows,
                    flows == 1 ? "flow" : "flows");
        }
        lastSnapshotId = configuration.snapshotId();
        reportEnvironment(configuration.environment());
        for (UnusableVersion unusable : configuration.unusableVersions()) {
            if (!unusableVersions.contains(unusable)) {
                // One that waits leaves every flow as it is.
                LOG.atLevel(unusable.effect() == UnusableVersion.Effect.WAITING ? Level.WARN : Level.ERROR)
                        .log(
                                "Version {} (ID {}) of flow \"{}\" (ID {}) cannot be used. {}. {}",
                                unusable.versionNumber(),
                                unusable.versionId(),
                                unusable.flowName(),
                                unusable.flowId(),
                                unusable.problem().text(),
                                consequenceOf(unusable));
            }
        }
        unusableVersions = configuration.unusableVersions();
        reportUnreadable(configuration.unreadableSettings());
        monitoredFlows.report(configuration);
        reportMissingStorage(configuration);
    }

    // Only possible after a start with saved flows, because the credential belongs to one environment.
    private void reportEnvironment(Environment current) {
        if (environment != null && environment.id() != current.id()) {
            LOG.error(
                    "This application started with the saved flows of the environment \"{}\" (ID {}), but it belongs to \"{}\""
                            + " (ID {}). It uses the right ones from now on. Users who started a flow in the meantime have to"
                            + " start again. Use different keys in each environment, so that this cannot happen",
                    environment.name(),
                    environment.id(),
                    current.name(),
                    current.id());
        }
        environment = current;
    }

    private void reportUnreadable(List<UnreadableSetting> unreadable) {
        for (UnreadableSetting setting : unreadable) {
            if (!unreadableSettings.contains(setting)) {
                LOG.error(
                        "The setting of flow \"{}\" (ID {}) cannot be read. {}. {}. All other flows are up to date."
                                + " Mostly this SDK is too old for the setting, so update it",
                        setting.flowName(),
                        setting.flowId(),
                        setting.problem(),
                        setting.usesLastSetting()
                                ? "The flow goes on with its last setting, so changes in the console do not reach it, also"
                                        + " not switching it off"
                                : "THIS FLOW PROTECTS NOTHING HERE, because there is no older setting");
            }
        }
        if (unreadable.isEmpty() && !unreadableSettings.isEmpty()) {
            LOG.info("The settings of all flows can be read again");
        }
        unreadableSettings = unreadable;
    }

    private static String consequenceOf(UnusableVersion unusable) {
        if (unusable.effect() == UnusableVersion.Effect.WAITING) {
            return "It does not start before this application can use it, unless somebody starts it anyway in the console."
                    + " Until then, nothing changes for requests";
        }
        if (!unusable.enabled() || unusable.enforcementMode() == EnforcementMode.CONTEXT_ONLY) {
            return "The flow checks nothing at the moment, so this changes nothing yet";
        }
        return consequenceOf(unusable.effect(), unusable.enforcementMode() == EnforcementMode.ENFORCE);
    }

    private static String consequenceOf(UnusableVersion.Effect effect, boolean isEnforced) {
        return switch (effect) {
            case WAITING -> "Nothing changes for requests";
            case OLDER_VERSION -> "New runs go on with an older version, so the flow still protects its requests";
            case UNAVAILABLE ->
                "There is no older one that can be used. "
                        + (isEnforced
                                ? "Requests for the stages of the flow in this application get 503 FLOW_UNAVAILABLE"
                                : "Requests for the stages of the flow pass unchecked, because it is not enforced");
            case UNPROTECTED ->
                "There is no older one that can be used, and not even which requests are its stages can be read."
                        + " NOTHING PROTECTS THEM: they pass unchecked"
                        + (isEnforced ? ", although the flow is enforced" : "");
            case RUNS_IN_PROGRESS -> "Only runs that already have it cannot be checked. New runs use another one";
        };
    }

    // The runs that clients keep use the clock of this computer, and those of other instances have to agree.
    void warnAboutClock(Duration difference) {
        boolean differs = difference.abs().compareTo(ACCEPTED_CLOCK_DIFFERENCE) > 0;
        if (differs && !clockDiffers) {
            LOG.warn(
                    "The clock of this computer is {} seconds {} the clock of guardian-server. Flows can expire too"
                            + " early or too late. Synchronise the clocks",
                    difference.abs().toSeconds(),
                    difference.isNegative() ? "behind" : "ahead of");
        }
        clockDiffers = differs;
    }

    private void reportMissingStorage(Configuration configuration) {
        List<String> affected = withoutStorage(configuration, Flow::stagesWithServerSideStorage);
        if (!affected.isEmpty() && !affected.equals(withoutStorage)) {
            LOG.error(
                    "Guardian cannot protect {}, because their runs need server-side storage, and this service has none."
                            + " Enforced flows answer them with 503. Set guardian.redis.url, or guardian.redis.host and the other properties below"
                            + " guardian.redis, to the Redis that all services of the flow share",
                    affected);
        }
        withoutStorage = affected;
        List<String> waiting = withoutStorage(configuration, Flow::waitingStagesWithServerSideStorage);
        if (!waiting.isEmpty() && !waiting.equals(waitingWithoutStorage)) {
            LOG.warn(
                    "A new version waits for this application. It needs server-side storage for {}, and this service has"
                            + " none. It does not start before that, unless somebody starts it anyway in the console. Until"
                            + " then, nothing changes for requests. Set guardian.redis.url, or guardian.redis.host and the"
                            + " other properties below guardian.redis, to the Redis that all services of the flow share",
                    waiting);
        }
        waitingWithoutStorage = waiting;
    }

    private List<String> withoutStorage(Configuration configuration, Function<Flow, List<String>> stages) {
        return hasServerSideStorage
                ? List.of()
                : configuration.flows().stream()
                        .filter(Flow::enabled)
                        .flatMap(flow -> stages.apply(flow).stream()
                                .map(stage -> "stage \"" + stage + "\" of flow \"" + flow.name() + "\" (ID " + flow.id()
                                        + ")"))
                        .toList();
    }
}
