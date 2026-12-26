package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.configuration.VersionProblem.Kind;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Turns a delivered flow version into one that can be enforced. */
final class FlowVersionReader {

    private final StageReader reader;
    private final StageRecognizer recognizer;

    /**
     * Creates a reader.
     *
     * @param serviceName the service that this application is
     */
    FlowVersionReader(String serviceName, SharedExpressions expressions) {
        this.reader = new StageReader(serviceName, expressions);
        this.recognizer = new StageRecognizer(serviceName, expressions);
    }

    FlowVersion read(JsonObject version) throws UnusableVersionException {
        try {
            requireKnownRules(version);
            List<Connector> connectors = readConnectors(version);
            Set<String> stagesWithSuccessor =
                    connectors.stream().map(Connector::fromStageKey).collect(Collectors.toSet());
            List<Stage> stages = new ArrayList<>();
            for (JsonObject stage : version.required("stages", JsonType.listOf(JsonType.OBJECT))) {
                stages.add(reader.read(stage, stagesWithSuccessor.contains(stage.required("stageKey", JsonType.TEXT))));
            }
            requireStages(connectors, stages);
            requireUsableLookups(stages);
            return new FlowVersion(
                    version.required("flowVersionId", JsonType.ID),
                    version.required("version", JsonType.NUMBER),
                    version.required("contextPropagationEnabled", JsonType.FLAG),
                    version.required("sharesRequests", JsonType.FLAG),
                    List.copyOf(stages),
                    connectors);
        } catch (JsonException exception) {
            throw new UnusableVersionException(Kind.VERSION_INVALID, exception.getMessage(), exception);
        }
    }

    /** What can be known about a version that cannot be used. */
    StageRecognizer.Result recognize(JsonObject version) {
        return recognizer.recognize(version);
    }

    // Comes first, because a rule that nobody here knows can change what everything else means.
    private static void requireKnownRules(JsonObject version) throws JsonException, UnusableVersionException {
        List<String> rules = version.required("requires", JsonType.listOf(JsonType.TEXT));
        if (!rules.isEmpty()) {
            throw new UnusableVersionException(
                    Kind.RULE_UNKNOWN,
                    "It needs the rules " + rules + ", which this version of the SDK does not know. Update the SDK");
        }
    }

    private static List<Connector> readConnectors(JsonObject version) throws JsonException {
        List<Connector> connectors = new ArrayList<>();
        for (JsonObject connector : version.required("connectors", JsonType.listOf(JsonType.OBJECT))) {
            connectors.add(new Connector(
                    connector.required("fromStageKey", JsonType.TEXT),
                    connector.required("toStageKey", JsonType.TEXT)));
        }
        return List.copyOf(connectors);
    }

    private static void requireStages(List<Connector> connectors, List<Stage> stages) throws UnusableVersionException {
        Set<String> keys = stages.stream().map(Stage::key).collect(Collectors.toSet());
        for (Connector connector : connectors) {
            if (!keys.contains(connector.fromStageKey()) || !keys.contains(connector.toStageKey())) {
                throw new UnusableVersionException(
                        Kind.VERSION_INVALID, "A connector leads from or to a stage that does not exist");
            }
        }
    }

    private static void requireUsableLookups(List<Stage> stages) throws UnusableVersionException {
        for (Stage stage : stages) {
            if (!stage.findsRunByLookup(true)) {
                continue;
            }
            if (stage.ownedByThisService() && stage.identifier().lookupParams() == null) {
                throw new UnusableVersionException(
                        Kind.VERSION_INVALID,
                        "Stage \"" + stage.name() + "\" finds its run with a lookup, but has no lookup parameters");
            }
            if (stage.isStoredIn(StoragePolicy.CLIENT)) {
                throw new UnusableVersionException(
                        Kind.VERSION_INVALID,
                        "Stage \"" + stage.name() + "\" finds its run with a lookup and"
                                + " has client-side storage. Then whoever sends the request would get the run. Use"
                                + " server-side storage for this stage");
            }
        }
    }
}
