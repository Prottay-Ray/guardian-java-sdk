package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/*
 * Reads the settings of all flows. One that cannot be read affects only its own flow, which goes on with the last one.
 * Decision 4 has the reasons.
 *
 * last: the settings to go on with, or null
 * isLoaded: whether a version is there. guardian-server may not deliver those of an older setting any more
 */
final class SettingsReader {

    private static final String VERSION_IDS = "versionIds";

    private final @Nullable FlowSettings last;
    private final Predicate<UUID> isLoaded;

    SettingsReader(@Nullable FlowSettings last, Predicate<UUID> isLoaded) {
        this.last = last;
        this.isLoaded = isLoaded;
    }

    // Throws when something is wrong that affects all flows.
    FlowSettings read(DeliveredSettings delivered) throws JsonException {
        Environment environment = readEnvironment(delivered.environment());
        List<JsonObject> used = new ArrayList<>();
        List<FlowSetting> flows = new ArrayList<>();
        List<UnreadableSetting> unreadable = new ArrayList<>();
        for (JsonObject flow : delivered.flows()) {
            // Without its ID, nobody knows which flow this is, and every one of them could be meant.
            long id = flow.required("id", JsonType.NUMBER);
            try {
                flows.add(FlowSetting.read(flow));
                used.add(flow);
            } catch (JsonException exception) {
                JsonObject lastOne = findLast(id, environment);
                if (lastOne != null) {
                    lastOne = withVersions(lastOne, flow);
                    flows.add(FlowSetting.read(lastOne));
                }
                used.add(lastOne == null ? flow : lastOne);
                unreadable.add(describe(id, flow, lastOne, String.valueOf(exception.getMessage())));
            }
        }
        return new FlowSettings(
                replaceFlows(delivered, used), environment, List.copyOf(flows), List.copyOf(unreadable));
    }

    // This is what gets saved, so the last setting is still there after a restart.
    private static DeliveredSettings replaceFlows(DeliveredSettings delivered, List<JsonObject> flows) {
        return new DeliveredSettings(
                delivered.snapshotId(),
                delivered.environment(),
                delivered.audienceId(),
                flows,
                delivered.clockDifference());
    }

    private static Environment readEnvironment(JsonObject environment) throws JsonException {
        return new Environment(
                environment.required("id", JsonType.NUMBER),
                environment.required("name", JsonType.TEXT),
                environment.required("type", JsonType.constantOf(EnvironmentType.class)));
    }

    private @Nullable JsonObject findLast(long id, Environment environment) throws JsonException {
        if (last == null || last.environment().id() != environment.id()) {
            return null;
        }
        if (last.flows().stream().noneMatch(flow -> flow.flowId() == id)) {
            return null;
        }
        for (JsonObject flow : last.delivered().flows()) {
            if (flow.required("id", JsonType.NUMBER) == id) {
                return flow;
            }
        }
        return null;
    }

    // Runs can have the new versions too, because other services may read the setting.
    private JsonObject withVersions(JsonObject lastOne, JsonObject flow) throws JsonException {
        Set<UUID> ids = new LinkedHashSet<>(
                find(flow, VERSION_IDS, JsonType.listOf(JsonType.ID)).orElse(List.of()));
        lastOne.required(VERSION_IDS, JsonType.listOf(JsonType.ID)).stream()
                .filter(isLoaded)
                .forEach(ids::add);
        Map<String, @Nullable Object> values = new LinkedHashMap<>(lastOne.values());
        values.put(VERSION_IDS, ids.stream().map(UUID::toString).toList());
        return JsonObject.read(JsonWriter.write(values));
    }

    private static UnreadableSetting describe(long id, JsonObject flow, @Nullable JsonObject lastOne, String problem) {
        String lastName =
                lastOne == null ? "" : find(lastOne, "name", JsonType.TEXT).orElse("");
        List<UUID> here = find(flow, VERSION_IDS, JsonType.listOf(JsonType.ID)).orElse(List.of());
        return new UnreadableSetting(
                id,
                find(flow, "name", JsonType.TEXT).orElse(lastName),
                Stream.of("nextVersionId", "publishedVersionId")
                        .flatMap(name -> find(flow, name, JsonType.ID).stream())
                        .filter(here::contains)
                        .distinct()
                        .toList(),
                problem,
                lastOne != null);
    }

    // Empty when the value is missing or cannot be read.
    private static <T> Optional<T> find(JsonObject flow, String name, JsonType<T> type) {
        try {
            return flow.optional(name, type);
        } catch (JsonException exception) {
            return Optional.empty();
        }
    }
}
