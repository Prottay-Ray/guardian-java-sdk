package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.ResolutionPolicy;
import io.github.prottayray.guardian.core.internal.configuration.StoragePolicy;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileConnector;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileIdentifier;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileStage;
import io.github.prottayray.guardian.spring.test.internal.FileFlow.FileValidator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Reads a flow file. A misspelled field is an error, because it would otherwise have no effect. */
final class FlowFileReader {

    private static final long FORMAT_VERSION = 1;
    private static final String NAME = "name";
    private static final Set<String> FLOW = Set.of(
            "formatVersion", NAME, "version", "contextPropagationEnabled", "sharesRequests", "stages", "connectors");
    private static final Set<String> STAGE = Set.of(
            "stageKey",
            NAME,
            "service",
            "type",
            "storagePolicy",
            "ttlMs",
            "contextWhitelist",
            "identifier",
            "validator");
    private static final Set<String> IDENTIFIER =
            Set.of("requestMatcher", "resolutionPolicy", "lookupParams", "indexParams");
    private static final Set<String> VALIDATOR =
            Set.of("delayMinMs", "delayMaxMs", "repeatMin", "repeatMax", "requestValidator", "responseValidator");
    private static final Set<String> CONNECTOR = Set.of("fromStageKey", "toStageKey");

    private FlowFileReader() {}

    static FileFlow read(byte[] content) throws JsonException {
        JsonObject json = JsonObject.read(content);
        long format = json.required("formatVersion", JsonType.NUMBER);
        if (format != FORMAT_VERSION) {
            throw new JsonException("formatVersion is " + format + ", and this version of the SDK only knows "
                    + FORMAT_VERSION + ". Update guardian-spring-boot-test, or export the flow again");
        }
        requireKnown(json, "The flow", FLOW);
        List<FileConnector> connectors = new ArrayList<>();
        for (JsonObject connector : json.required("connectors", JsonType.listOf(JsonType.OBJECT))) {
            requireKnown(connector, "A connector", CONNECTOR);
            connectors.add(new FileConnector(
                    connector.required("fromStageKey", JsonType.TEXT),
                    connector.required("toStageKey", JsonType.TEXT)));
        }
        List<FileStage> stages = new ArrayList<>();
        for (JsonObject stage : json.required("stages", JsonType.listOf(JsonType.OBJECT))) {
            stages.add(readStage(stage, connectors));
        }
        return new FileFlow(
                json.required(NAME, JsonType.TEXT),
                json.optional("version", JsonType.NUMBER).orElse(1L),
                json.required("contextPropagationEnabled", JsonType.FLAG),
                json.optional("sharesRequests", JsonType.FLAG).orElse(false),
                List.copyOf(stages),
                List.copyOf(connectors));
    }

    private static FileStage readStage(JsonObject stage, List<FileConnector> connectors) throws JsonException {
        String key = stage.required("stageKey", JsonType.TEXT);
        String name = stage.required(NAME, JsonType.TEXT);
        String place = "Stage \"" + name + "\"";
        requireKnown(stage, place, STAGE);
        String type = stage.optional("type", JsonType.TEXT).orElse("API");
        if (!"API".equals(type)) {
            throw new JsonException(place + " has the unknown type " + type);
        }
        Optional<JsonObject> validator = stage.optional("validator", JsonType.OBJECT);
        boolean repeats = connectors.contains(new FileConnector(key, key));
        return new FileStage(
                key,
                name,
                stage.required("service", JsonType.TEXT),
                stage.optional("storagePolicy", JsonType.constantOf(StoragePolicy.class))
                        .orElse(null),
                stage.optional("ttlMs", JsonType.NUMBER).orElse(null),
                stage.optional("contextWhitelist", JsonType.listOf(JsonType.TEXT))
                        .orElse(null),
                readIdentifier(stage.required("identifier", JsonType.OBJECT), place),
                validator.isEmpty() ? FileValidator.DEFAULT : readValidator(validator.get(), place, repeats));
    }

    private static FileIdentifier readIdentifier(JsonObject identifier, String place) throws JsonException {
        requireKnown(identifier, "The identifier of " + place, IDENTIFIER);
        return new FileIdentifier(
                identifier.required("requestMatcher", JsonType.TEXT),
                identifier.required("resolutionPolicy", JsonType.constantOf(ResolutionPolicy.class)),
                identifier.optional("lookupParams", JsonType.TEXT).orElse(null),
                identifier.optional("indexParams", JsonType.TEXT).orElse(null));
    }

    private static FileValidator readValidator(JsonObject validator, String place, boolean repeats)
            throws JsonException {
        requireKnown(validator, "The validator of " + place, VALIDATOR);
        long repeatMin = validator.optional("repeatMin", JsonType.NUMBER).orElse(1L);
        // The same as in guardian-server: without a maximum, a stage only repeats when a connector leads to itself.
        Long unlimited = repeats || repeatMin > 1 ? null : Long.valueOf(1);
        return new FileValidator(
                validator.optional("delayMinMs", JsonType.NUMBER).orElse(0L),
                validator.optional("delayMaxMs", JsonType.NUMBER).orElse(null),
                repeatMin,
                validator.optional("repeatMax", JsonType.NUMBER).orElse(unlimited),
                validator.optional("requestValidator", JsonType.TEXT).orElse(null),
                validator.optional("responseValidator", JsonType.TEXT).orElse(null));
    }

    private static void requireKnown(JsonObject json, String place, Set<String> known) throws JsonException {
        Set<String> unknown = new TreeSet<>(json.values().keySet());
        unknown.removeAll(known);
        if (!unknown.isEmpty()) {
            throw new JsonException(
                    place + " has the unknown fields " + unknown + ". Known are " + new TreeSet<>(known));
        }
    }
}
