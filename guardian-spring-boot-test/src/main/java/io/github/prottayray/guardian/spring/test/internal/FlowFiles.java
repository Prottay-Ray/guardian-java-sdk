package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDelivery;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.configuration.EnforcementMode;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

/** Delivers flows from files instead of guardian-server. The number of a file is the ID of its flow. */
final class FlowFiles implements ConfigurationDelivery {

    private static final String SNAPSHOT = "files";
    // Every new run uses the version, however far a clock is behind.
    private static final String LONG_AGO = "1970-01-01T00:00:00Z";

    // Flows that a test uses together are of one project, so that they can share requests.
    private static final long PROJECT = 1;

    private final String serviceName;
    private final List<String> places;
    private final List<FileFlow> flows = new ArrayList<>();

    /**
     * Reads the files.
     *
     * @throws IllegalStateException when one of them cannot be used. The message says what to change
     */
    FlowFiles(List<String> places, ResourceLoader resources, String serviceName) {
        this.serviceName = serviceName;
        this.places = places;
        Set<String> names = new HashSet<>();
        for (String place : places) {
            FileFlow flow = read(place, resources.getResource(place));
            requireNoProblems(place, FlowFileCheck.problemsOf(flow));
            if (!flow.services().contains(serviceName)) {
                throw invalid(
                        place,
                        "No stage belongs to this application, which is the service \"" + serviceName
                                + "\". The flow has stages of " + flow.services()
                                + ". The name comes from guardian.service-name or spring.application.name");
            }
            if (!names.add(flow.name())) {
                throw invalid(place, "Another file has a flow with the same name \"" + flow.name() + "\"");
            }
            flows.add(flow);
        }
    }

    private static FileFlow read(String place, Resource resource) {
        try {
            return FlowFileReader.read(resource.getContentAsByteArray());
        } catch (IOException exception) {
            throw new IllegalStateException(
                    "The flow file " + place
                            + " in @GuardianFlows cannot be read. Without a prefix such as file:, it has"
                            + " to be on the classpath, for example in src/test/resources",
                    exception);
        } catch (JsonException exception) {
            throw new IllegalStateException(message(place, String.valueOf(exception.getMessage())), exception);
        }
    }

    private static void requireNoProblems(String place, List<String> problems) {
        if (!problems.isEmpty()) {
            throw invalid(place, String.join("\n  ", problems));
        }
    }

    /** Says that a file cannot be used. */
    IllegalStateException invalid(long flowId, String problem) {
        return invalid(places.get((int) flowId - 1), problem);
    }

    private static IllegalStateException invalid(String place, String problem) {
        return new IllegalStateException(message(place, problem));
    }

    private static String message(String place, String problem) {
        return "The flow file " + place + " cannot be used:\n  " + problem;
    }

    @Override
    public String serviceName() {
        return serviceName;
    }

    @Override
    public Optional<DeliveredSettings> loadSettings(@Nullable String completeSnapshotId) {
        if (SNAPSHOT.equals(completeSnapshotId)) {
            return Optional.empty();
        }
        List<JsonObject> settings = new ArrayList<>();
        for (int index = 0; index < flows.size(); index++) {
            long id = index + 1L;
            settings.add(toJson(Map.of(
                    "id",
                    id,
                    "projectId",
                    PROJECT,
                    "name",
                    flows.get(index).name(),
                    "enabled",
                    true,
                    "enforcementMode",
                    EnforcementMode.ENFORCE.name(),
                    "publishedVersionId",
                    versionId(id).toString(),
                    "effectiveAt",
                    LONG_AGO,
                    "versionIds",
                    List.of(versionId(id).toString()))));
        }
        JsonObject environment = toJson(Map.of("id", 1L, "name", "Tests", "type", "DEVELOPMENT"));
        return Optional.of(new DeliveredSettings(SNAPSHOT, environment, null, settings, Duration.ZERO));
    }

    @Override
    public List<JsonObject> loadVersions(List<UUID> ids) {
        return ids.stream()
                .map(id -> toJson(DeliveredVersion.of(id, flows.get((int) id.getLeastSignificantBits() - 1))))
                .toList();
    }

    private static UUID versionId(long flowId) {
        return new UUID(0, flowId);
    }

    private static JsonObject toJson(Map<String, Object> values) {
        try {
            return JsonObject.read(JsonWriter.write(values));
        } catch (JsonException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
