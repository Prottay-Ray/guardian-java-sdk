package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * What the server says about all flows, without the versions themselves.
 *
 * @param delivered the same as it came from the server, to save it
 */
record FlowSettings(DeliveredSettings delivered, Environment environment, List<FlowSetting> flows) {

    static FlowSettings read(DeliveredSettings delivered) throws JsonException {
        JsonObject environment = delivered.environment();
        List<FlowSetting> flows = new ArrayList<>();
        for (JsonObject flow : delivered.flows()) {
            flows.add(FlowSetting.read(flow, delivered.clockDifference()));
        }
        return new FlowSettings(
                delivered,
                new Environment(
                        environment.required("id", JsonType.NUMBER),
                        environment.required("name", JsonType.TEXT),
                        environment.required("type", JsonType.constantOf(EnvironmentType.class))),
                List.copyOf(flows));
    }

    /** The versions without which new runs cannot start. */
    List<UUID> versionsForNewRuns() {
        return flows.stream()
                .flatMap(flow -> flow.versionsForNewRuns().stream())
                .toList();
    }

    /** All versions that a run can have, including the ones for new runs. */
    List<UUID> allVersions() {
        return flows.stream().flatMap(flow -> flow.versionIds().stream()).toList();
    }
}
