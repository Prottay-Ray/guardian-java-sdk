package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Turns a delivered document into a {@link Configuration}. Only one thread may use it.
 *
 * <p>A version that cannot be used affects only its own flow. Everything else that is wrong rejects the document.
 */
final class ConfigurationCompiler {

    private static final String FLOW = "flow";

    private final SharedExpressions expressions = new SharedExpressions();
    private final FlowVersionReader versionReader;
    private final Clock clock;
    // A published version never changes, so a refresh only compiles the new ones.
    private Map<JsonObject, CompiledVersion> knownVersions = Map.of();

    ConfigurationCompiler(String serviceName, Clock clock) {
        this.versionReader = new FlowVersionReader(serviceName, expressions);
        this.clock = clock;
    }

    /**
     * Compiles a document.
     *
     * @param current the configuration that is in use, or null
     */
    Configuration compile(ConfigurationDocument document, @Nullable Configuration current) throws JsonException {
        Environment environment = readEnvironment(document.environment());
        Map<Long, DeliveredFlow> flows = compileFlows(document);
        Instant now = clock.instant();
        List<Flow> compiledFlows = new ArrayList<>();
        flows.forEach((flowId, flow) -> compiledFlows.add(flow.toFlow(lastUsed(current, flowId, now))));
        return new Configuration(
                document.snapshotId(),
                environment,
                document.audienceId(),
                compiledFlows.stream()
                        .sorted(Comparator.comparingLong(Flow::id))
                        .toList(),
                flows.values().stream()
                        .flatMap(flow -> flow.unusableVersions().stream())
                        .toList());
    }

    private Map<Long, DeliveredFlow> compileFlows(ConfigurationDocument document) throws JsonException {
        Map<JsonObject, CompiledVersion> compiledVersions = new HashMap<>();
        Map<Long, DeliveredFlow> flows = new LinkedHashMap<>();
        for (JsonObject item : document.flowVersions()) {
            // The setting of the flow can change, and everything else belongs to the version.
            JsonObject content = item.without(FLOW);
            CompiledVersion version = knownVersions.get(content);
            if (version == null) {
                version = CompiledVersion.compile(content, versionReader);
            }
            compiledVersions.put(content, version);
            FlowSetting setting = FlowSetting.read(item.required(FLOW, JsonType.OBJECT), document.clockDifference());
            flowOf(setting, flows).add(version);
        }
        knownVersions = compiledVersions;
        expressions.removeUnused();
        return flows;
    }

    private static DeliveredFlow flowOf(FlowSetting setting, Map<Long, DeliveredFlow> flows) {
        return flows.computeIfAbsent(setting.flowId(), id -> new DeliveredFlow(setting));
    }

    private static Environment readEnvironment(JsonObject environment) throws JsonException {
        return new Environment(
                environment.required("id", JsonType.NUMBER),
                environment.required("name", JsonType.TEXT),
                environment.required("type", JsonType.constantOf(EnvironmentType.class)));
    }

    private static @Nullable FlowVersion lastUsed(@Nullable Configuration current, long flowId, Instant now) {
        return Optional.ofNullable(current)
                .flatMap(configuration -> configuration.flow(flowId))
                .flatMap(flow -> flow.versionForNewRuns(now))
                .orElse(null);
    }
}
