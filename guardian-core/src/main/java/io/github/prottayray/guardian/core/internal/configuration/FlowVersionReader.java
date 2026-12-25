package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionCompiler;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ExpressionKind;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Turns a delivered flow version into one that can be enforced. */
final class FlowVersionReader {

    private final ExpressionCompiler expressionCompiler = new ExpressionCompiler();

    private final String serviceName;

    /**
     * Creates a reader.
     *
     * @param serviceName the service that this application is
     */
    FlowVersionReader(String serviceName) {
        this.serviceName = serviceName;
    }

    FlowVersion read(JsonObject version) throws UnusableVersionException {
        try {
            List<Connector> connectors = readConnectors(version);
            Set<Long> stagesWithSuccessor =
                    connectors.stream().map(Connector::fromStageId).collect(Collectors.toSet());
            List<Stage> stages = new ArrayList<>();
            for (JsonObject stage : version.required("stages", JsonType.listOf(JsonType.OBJECT))) {
                stages.add(readStage(stage, stagesWithSuccessor.contains(stage.required("id", JsonType.NUMBER))));
            }
            requireStages(connectors, stages);
            requireSupportedStorage(stages);
            return new FlowVersion(
                    version.required("flowVersionId", JsonType.NUMBER),
                    version.required("version", JsonType.NUMBER),
                    version.required("contextPropagationEnabled", JsonType.FLAG),
                    List.copyOf(stages),
                    connectors);
        } catch (JsonException exception) {
            throw new UnusableVersionException(exception.getMessage(), exception);
        }
    }

    private static List<Connector> readConnectors(JsonObject version) throws JsonException {
        List<Connector> connectors = new ArrayList<>();
        for (JsonObject connector : version.required("connectors", JsonType.listOf(JsonType.OBJECT))) {
            connectors.add(new Connector(
                    connector.required("fromStageId", JsonType.NUMBER),
                    connector.required("toStageId", JsonType.NUMBER)));
        }
        return List.copyOf(connectors);
    }

    private static void requireStages(List<Connector> connectors, List<Stage> stages) throws UnusableVersionException {
        Set<Long> stageIds = stages.stream().map(Stage::id).collect(Collectors.toSet());
        for (Connector connector : connectors) {
            if (!stageIds.contains(connector.fromStageId()) || !stageIds.contains(connector.toStageId())) {
                throw new UnusableVersionException("A connector leads from or to a stage that does not exist");
            }
        }
    }

    // Redis comes with step 4 of the order of work in the README.
    private static void requireSupportedStorage(List<Stage> stages) throws UnusableVersionException {
        for (Stage stage : stages) {
            boolean isStoredInRedis = stage.state() != null && stage.state().storagePolicy() == StoragePolicy.SERVER;
            if (isStoredInRedis || stage.identifier().lookupParams() != null) {
                throw new UnusableVersionException("Stage \"" + stage.name() + "\" uses "
                        + (isStoredInRedis ? "the storage policy SERVER" : "a lookup")
                        + ", and this version of the Guardian SDK cannot store runs in Redis yet. Use only the storage"
                        + " policy CLIENT and stages that find their run with the cookie");
            }
        }
    }

    private Stage readStage(JsonObject stage, boolean hasSuccessor) throws JsonException, UnusableVersionException {
        String name = stage.required("name", JsonType.TEXT);
        try {
            return new Stage(
                    stage.required("id", JsonType.NUMBER),
                    stage.required("stageKey", JsonType.TEXT),
                    serviceName.equals(stage.required("serviceName", JsonType.TEXT)),
                    name,
                    readIdentifier(stage.required("identifier", JsonType.OBJECT)),
                    readValidator(stage.required("validator", JsonType.OBJECT)),
                    hasSuccessor ? readState(stage) : null);
        } catch (ExpressionException exception) {
            throw new UnusableVersionException(
                    "An expression of stage \"" + name + "\" does not compile: " + exception.getMessage(), exception);
        }
    }

    private static Stage.StoredState readState(JsonObject stage) throws JsonException {
        return new Stage.StoredState(
                stage.required("storagePolicy", JsonType.constantOf(StoragePolicy.class)),
                Duration.ofMillis(stage.required("ttlMs", JsonType.NUMBER)),
                stage.optional("contextWhitelist", JsonType.listOf(JsonType.TEXT))
                        .map(Set::copyOf)
                        .orElse(null));
    }

    private StageIdentifier readIdentifier(JsonObject identifier) throws JsonException, ExpressionException {
        return new StageIdentifier(
                expressionCompiler.compile(
                        ExpressionKind.REQUEST_MATCHER, identifier.required("requestMatcher", JsonType.TEXT)),
                identifier.required("resolutionPolicy", JsonType.constantOf(ResolutionPolicy.class)),
                compileOptional(ExpressionKind.LOOKUP_PARAMS, identifier.optional("lookupParams", JsonType.TEXT)),
                compileOptional(ExpressionKind.INDEX_PARAMS, identifier.optional("indexParams", JsonType.TEXT)));
    }

    private StageValidator readValidator(JsonObject validator) throws JsonException, ExpressionException {
        return new StageValidator(
                Duration.ofMillis(validator.required("delayMinMs", JsonType.NUMBER)),
                validator
                        .optional("delayMaxMs", JsonType.NUMBER)
                        .map(Duration::ofMillis)
                        .orElse(null),
                validator.required("repeatMin", JsonType.NUMBER),
                validator.optional("repeatMax", JsonType.NUMBER).orElse(null),
                compileOptional(
                        ExpressionKind.REQUEST_VALIDATOR, validator.optional("requestValidator", JsonType.TEXT)),
                compileOptional(
                        ExpressionKind.RESPONSE_VALIDATOR, validator.optional("responseValidator", JsonType.TEXT)));
    }

    private @Nullable Expression compileOptional(ExpressionKind kind, Optional<String> source)
            throws ExpressionException {
        return source.isEmpty() ? null : expressionCompiler.compile(kind, source.get());
    }
}
