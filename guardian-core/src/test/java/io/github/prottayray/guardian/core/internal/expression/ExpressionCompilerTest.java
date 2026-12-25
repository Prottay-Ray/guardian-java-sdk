package io.github.prottayray.guardian.core.internal.expression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExpressionCompilerTest {

    private final ExpressionCompiler compiler = new ExpressionCompiler();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "request.method == 'POST' && request.path == '/payments'",
                "request.path.matches('^/pay[a-z]+$')",
                "request.body.tags.exists(tag, tag == 'b') && size(request.body.tags) == 2",
                "timestamp(request.body.at).getFullYear() == 2026 && duration('5m') < duration('6m')",
                "!has(request.body.missing)"
            })
    void whenMatcherFits_thenItReturnsTrue(String source) throws ExpressionException {
        Map<String, Object> body = Map.of("tags", List.of("a", "b"), "at", "2026-12-25T00:00:00Z");
        Map<String, Object> request = Map.of("method", "POST", "path", "/payments", "body", body);

        Object result = compiler.compile(ExpressionKind.REQUEST_MATCHER, source).evaluate(Map.of("request", request));

        assertThat(result).isEqualTo(true);
    }

    @Test
    void whenExpressionReturnsGroups_thenTheyKeepTheirTypes() throws ExpressionException {
        Expression expression =
                compiler.compile(ExpressionKind.INDEX_PARAMS, "{'booking': [context.id, context.user]}");

        assertThat(expression.evaluate(Map.of("context", Map.of("id", 5L, "user", "u1"))))
                .isEqualTo(Map.of("booking", List.of(5L, "u1")));
    }

    @Test
    void whenExpressionReturnsWrongType_thenItIsRejected() {
        assertInvalid(ExpressionKind.REQUEST_MATCHER, "'text'", "must return true or false but returns string");
        assertInvalid(ExpressionKind.LOOKUP_PARAMS, "true", "must return a map of group names to value lists");
    }

    @Test
    void whenExpressionReadsVariableOfAnotherKind_thenItIsRejected() {
        assertInvalid(ExpressionKind.REQUEST_MATCHER, "context.id == 1", "undeclared reference to 'context'");
        assertInvalid(ExpressionKind.REQUEST_VALIDATOR, "response.statusCode == 1", "undeclared reference");
    }

    @Test
    void whenExpressionHasSyntaxError_thenMessageFitsInOneLine() {
        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> compiler.compile(ExpressionKind.REQUEST_MATCHER, "request.method = 'POST'"))
                .satisfies(exception -> assertThat(exception.getMessage()).doesNotContain("\n"));
    }

    @Test
    void whenValueIsMissing_thenMessageContainsNoPrivateValues() throws ExpressionException {
        Expression expression = compiler.compile(ExpressionKind.REQUEST_MATCHER, "request.body.id == 1");

        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> expression.evaluate(Map.of("request", Map.of("body", Map.of("card", "4111")))))
                .withMessage("The expression failed with ATTRIBUTE_NOT_FOUND")
                .withNoCause();
    }

    @Test
    void whenLoopTakesTooLong_thenItFails() throws ExpressionException {
        Expression expression =
                compiler.compile(ExpressionKind.REQUEST_MATCHER, "request.body.all(x, request.body.all(y, x == y))");
        Map<String, Object> request = Map.of("body", Collections.nCopies(100_000, 1L));

        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> expression.evaluate(Map.of("request", request)));
    }

    private void assertInvalid(ExpressionKind kind, String source, String message) {
        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> compiler.compile(kind, source))
                .withMessageContaining(message);
    }
}
