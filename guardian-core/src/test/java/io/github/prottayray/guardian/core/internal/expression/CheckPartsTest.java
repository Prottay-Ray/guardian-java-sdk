package io.github.prottayray.guardian.core.internal.expression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CheckPartsTest {

    private static final Map<String, Object> VARIABLES = Map.of(
            "request",
            Map.of("method", "POST", "body", Map.of("tripId", "4111", "price", 5L, "items", List.of(1L, 2L))),
            "context",
            Map.of("tripId", 4111L, "price", 6L, "trip", 4111L));

    private final ExpressionCompiler compiler = new ExpressionCompiler();

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "request.body.price == context.price ; request.body.price == context.price",
                "request.method == 'POST' && request.body.price==context.price && has(request.body.none)"
                        + " ; request.body.price == context.price",
                "has(request.body.price) && (request.body.price > 5 || context.price < 6)"
                        + " ; request.body.price > 5 || context.price < 6",
                "request.method == 'POST' && request.body.items.exists(i, i > 2)"
                        + " ; request.body.items.exists(i, i > 2)",
                "request.body.none == 1 && request.method == 'GET' ; request.method == \"GET\"",
                "!has(request.body.price) && request.method == 'POST' ; !has(request.body.price)"
            })
    void whenPartOfCheckIsFalse_thenItIsNamed(String source, String part) throws ExpressionException {
        assertThat(check(source).findFailedPart(VARIABLES)).contains(part);
    }

    @Test
    void whenAllPartsAreTrue_thenNoneIsNamed() throws ExpressionException {
        assertThat(check("request.body.price == 5 && context.price == 6").findFailedPart(VARIABLES))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "request.body.tripId == context.tripId",
        "context.tripId == request.body.tripId",
        "context.tripId == '4111'",
        "5 == request.body.tripId",
        "(request.method == 'GET' || request.body.tripId == context.tripId)"
    })
    void whenTextIsComparedWithNumber_thenReasonSaysSo(String source) throws ExpressionException {
        assertThat(check("request.method == 'POST' && " + source).findFailedPart(VARIABLES))
                .hasValueSatisfying(reason -> assertThat(reason)
                        .contains("It compares a text with a number, which are never equal")
                        .contains("string(context.tripId)"));
    }

    @Test
    void whenPartHasError_thenMessageNamesIt() throws ExpressionException {
        Expression check = check("request.method == 'POST' && request.body.none == 1 && context.price == 6");

        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> check.findFailedPart(VARIABLES))
                .withMessage("The expression failed with ATTRIBUTE_NOT_FOUND in request.body.none == 1")
                .withNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"'trip-' + context.tripId == 'trip-4111'", "request.body.tripId < context.tripId"})
    void whenTextIsJoinedOrOrderedWithNumber_thenMessageSaysHowToConvert(String source) throws ExpressionException {
        Expression check = check(source);

        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> check.findFailedPart(VARIABLES))
                .withMessageContaining("a text and a number")
                .withMessageContaining("string(context.tripId)")
                .satisfies(exception -> assertThat(exception.getMessage()).doesNotContain("OVERLOAD"));
    }

    @Test
    void whenAnotherComparisonIsTheReason_thenNothingIsSaidAboutTypes() throws ExpressionException {
        assertThat(check("!(request.body.tripId == context.tripId || request.method == 'POST')")
                        .findFailedPart(VARIABLES))
                .hasValueSatisfying(reason -> assertThat(reason).doesNotContain("a text with a number"));
    }

    @ParameterizedTest
    @CsvSource({"REQUEST_MATCHER, request.segments[1] == 'x'", "LOOKUP_PARAMS, {'trip': [request.segments[1]]}"})
    void whenMatcherOrLookupHasError_thenMessageNamesTheExpression(ExpressionKind kind, String source)
            throws ExpressionException {
        Expression expression = compiler.compile(kind, source);
        Map<String, Object> variables = Map.of("request", Map.of("segments", List.of("trips")));

        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> expression.evaluate(variables))
                .withMessageEndingWith(" in " + source);
    }

    @Test
    void whenPartIsLong_thenItIsShortAndInOneLine() throws ExpressionException {
        String source = "request.method == 'GET\\n" + "x".repeat(1_000) + "'";

        assertThat(check(source).findFailedPart(VARIABLES))
                .hasValueSatisfying(part ->
                        assertThat(part).hasSizeLessThan(210).endsWith("...").doesNotContain("\n"));
    }

    private Expression check(String source) throws ExpressionException {
        return compiler.compile(ExpressionKind.REQUEST_VALIDATOR, source);
    }
}
