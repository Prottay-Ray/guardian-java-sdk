package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.configuration.VersionProblem.Kind;
import io.github.prottayray.guardian.core.internal.expression.Expression;
import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ExpressionKind;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

final class StageReader {

    private static final String CONTEXT_KEYS = "contextKeys";

    private final String serviceName;
    private final SharedExpressions expressions;

    StageReader(String serviceName, SharedExpressions expressions) {
        this.serviceName = serviceName;
        this.expressions = expressions;
    }

    Stage read(JsonObject stage, boolean hasSuccessor) throws JsonException, UnusableVersionException {
        String name = stage.required("name", JsonType.TEXT);
        boolean isOwn = serviceName.equals(stage.required("serviceName", JsonType.TEXT));
        try {
            return new Stage(
                    stage.required("stageKey", JsonType.TEXT),
                    isOwn,
                    name,
                    readIdentifier(stage.required("identifier", JsonType.OBJECT), isOwn),
                    readValidator(stage.required("validator", JsonType.OBJECT)),
                    hasSuccessor ? readState(stage) : null,
                    !hasSuccessor && readStoragePolicy(stage).equals(Optional.of(StoragePolicy.SERVER)));
        } catch (ExpressionException exception) {
            throw new UnusableVersionException(
                    Kind.EXPRESSION_INVALID,
                    "An expression of stage \"" + name + "\" does not compile: " + exception.getMessage(),
                    exception);
        }
    }

    private static Optional<StoragePolicy> readStoragePolicy(JsonObject stage) throws JsonException {
        return stage.optional("storagePolicy", JsonType.constantOf(StoragePolicy.class));
    }

    private static Stage.StoredState readState(JsonObject stage) throws JsonException {
        // Null keeps every value. When the field is missing, nobody knows which values may be kept.
        if (!stage.values().containsKey(CONTEXT_KEYS)) {
            throw new JsonException(CONTEXT_KEYS + " is missing");
        }
        return new Stage.StoredState(
                stage.required("storagePolicy", JsonType.constantOf(StoragePolicy.class)),
                Duration.ofMillis(stage.required("ttlMs", JsonType.NUMBER)),
                stage.optional(CONTEXT_KEYS, JsonType.listOf(JsonType.TEXT))
                        .map(Set::copyOf)
                        .orElse(null));
    }

    private StageIdentifier readIdentifier(JsonObject identifier, boolean isOwn)
            throws JsonException, ExpressionException {
        // guardian-server only sends an expression to the services that evaluate it.
        Optional<String> matcher = isOwn
                ? Optional.of(identifier.required("requestMatcher", JsonType.TEXT))
                : identifier.optional("requestMatcher", JsonType.TEXT);
        return new StageIdentifier(
                compileOptional(ExpressionKind.REQUEST_MATCHER, matcher),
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
        return source.isEmpty() ? null : expressions.compile(kind, source.get());
    }
}
