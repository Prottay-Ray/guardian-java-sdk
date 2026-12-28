package io.github.prottayray.guardian.spring.internal.health;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.RefreshHistory;
import io.github.prottayray.guardian.core.internal.redis.RedisState;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Says whether Guardian can protect everything that it should. It only reads what is known already, so it never waits.
 *
 * <p>There is no answer for "down" on purpose: it would take an application out of service that still works.
 */
public final class GuardianHealth {

    private final ConfigurationRefresher refresher;
    private final RedisStores stores;

    public GuardianHealth(ConfigurationRefresher refresher, RedisStores stores) {
        this.refresher = refresher;
        this.stores = stores;
    }

    /** Looks at the state now. */
    public Report report() {
        RefreshHistory history = refresher.history();
        Configuration configuration = refresher.current().orElse(null);
        RedisState redis = stores.state();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("configuration", configuration == null ? "MISSING" : "LOADED");
        history.upToDateAt().ifPresent(time -> details.put("upToDateAt", time.toString()));
        history.lastFailure().ifPresent(reason -> details.put("refreshFailed", reason.name()));
        details.put("redis", redis.name());
        if (configuration == null) {
            return new Report(false, details);
        }
        List<String> withoutStorage = redis == RedisState.NOT_CONFIGURED ? flowsWithRedis(configuration) : List.of();
        List<String> unusable = unusableVersions(configuration);
        List<String> unreadable = unreadableSettings(configuration);
        details.put("environment", configuration.environment().name());
        details.put("flows", configuration.flows().size());
        putUnlessEmpty(details, "unusableVersions", unusable);
        putUnlessEmpty(details, "unreadableSettings", unreadable);
        // Somebody wants this, so it is no reason for UNKNOWN.
        putUnlessEmpty(details, "monitoredFlows", namesOf(configuration, Flow::monitoredByService));
        putUnlessEmpty(details, "flowsWithoutRedis", withoutStorage);
        boolean isRedisFine = redis == RedisState.AVAILABLE || redis == RedisState.NOT_CONFIGURED;
        return new Report(
                history.lastFailure().isEmpty()
                        && isRedisFine
                        && Stream.of(unusable, unreadable, withoutStorage).allMatch(List::isEmpty),
                details);
    }

    private static List<String> unusableVersions(Configuration configuration) {
        return configuration.unusableVersions().stream()
                .map(version -> "version " + version.versionNumber() + " of "
                        + name(version.flowName(), version.flowId()) + ": " + version.effect())
                .toList();
    }

    private static List<String> unreadableSettings(Configuration configuration) {
        return configuration.unreadableSettings().stream()
                .map(setting -> name(setting.flowName(), setting.flowId()) + ": "
                        + (setting.usesLastSetting() ? "LAST_SETTING" : "UNPROTECTED"))
                .toList();
    }

    private static List<String> flowsWithRedis(Configuration configuration) {
        return namesOf(
                configuration,
                flow -> flow.enabled() && !flow.stagesWithServerSideStorage().isEmpty());
    }

    private static List<String> namesOf(Configuration configuration, Predicate<Flow> which) {
        return configuration.flows().stream()
                .filter(which)
                .map(flow -> name(flow.name(), flow.id()))
                .toList();
    }

    private static String name(String flowName, long flowId) {
        return "flow \"" + flowName + "\" (ID " + flowId + ")";
    }

    private static void putUnlessEmpty(Map<String, Object> details, String key, List<String> values) {
        if (!values.isEmpty()) {
            details.put(key, values);
        }
    }

    /**
     * The state of Guardian.
     *
     * @param works whether nothing needs attention
     * @param details without secrets and addresses
     */
    public record Report(boolean works, Map<String, Object> details) {}
}
