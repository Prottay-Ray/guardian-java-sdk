package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.expression.ExpressionException;
import io.github.prottayray.guardian.core.internal.expression.ExpressionKind;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.util.ArrayList;
import java.util.List;

/*
 * Reads from a version that cannot be used which requests are its stages. guardian-server promises that the fields for
 * this mean the same in all of 1.x, whatever rules a version needs.
 */
final class StageRecognizer {

    private final String serviceName;
    private final SharedExpressions expressions;

    StageRecognizer(String serviceName, SharedExpressions expressions) {
        this.serviceName = serviceName;
        this.expressions = expressions;
    }

    Result recognize(JsonObject version) {
        List<JsonObject> delivered;
        try {
            delivered = version.required("stages", JsonType.listOf(JsonType.OBJECT));
        } catch (JsonException exception) {
            return new Result(List.of(), false);
        }
        List<UncheckableStage> stages = new ArrayList<>();
        boolean isComplete = true;
        for (JsonObject stage : delivered) {
            try {
                if (serviceName.equals(stage.required("serviceName", JsonType.TEXT))) {
                    stages.add(read(stage));
                }
            } catch (JsonException | ExpressionException exception) {
                // The log already has the problem of the version.
                isComplete = false;
            }
        }
        return new Result(List.copyOf(stages), isComplete);
    }

    private UncheckableStage read(JsonObject stage) throws JsonException, ExpressionException {
        String matcher = stage.required("identifier", JsonType.OBJECT).required("requestMatcher", JsonType.TEXT);
        return new UncheckableStage(
                stage.required("stageKey", JsonType.TEXT),
                stage.required("name", JsonType.TEXT),
                expressions.compile(ExpressionKind.REQUEST_MATCHER, matcher));
    }

    // Not complete when a stage cannot be recognized, so that nobody knows which requests it is.
    record Result(List<UncheckableStage> stages, boolean isComplete) {}
}
