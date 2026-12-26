package io.github.prottayray.guardian.core.internal.expression;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The request is always {@code POST /pay/42} with a body that has an ID. */
class QuickCheckTest {

    private static final Map<String, Object> REQUEST =
            Map.of("method", "POST", "path", "/pay/42", "segments", List.of("pay", "42"), "body", Map.of("id", 1L));

    private final ExpressionCompiler compiler = new ExpressionCompiler();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "request.method == 'GET'",
                "'GET' == request.method",
                "request.method == 'POST' && request.path == '/pay'",
                "request.path.startsWith('/book')",
                "request.path.endsWith('/43') && request.body.id == 1",
                // CEL also says false here, although the other side fails.
                "request.body.missing == 1 && request.method == 'GET'",
                "request.method == 'GET' || request.method == 'PUT'",
                "size(request.segments) == 3 && request.segments[2] == 'x'",
                "3 == request.segments.size()",
                "request.segments[0] == 'book'",
                "'43' == request.segments[1] && request.body.id == 1",
                "(request.method == 'GET' || request.path == '/x') && request.path.matches('.*')"
            })
    void whenMethodOrPathMakeConditionFalse_thenQuickCheckAndCelAgree(String source) throws ExpressionException {
        Expression expression = compiler.compile(ExpressionKind.REQUEST_MATCHER, source);

        assertThat(expression.isRuledOut(REQUEST)).isTrue();
        assertThat(expression.evaluate(Map.of("request", REQUEST))).isEqualTo(false);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "request.method == 'POST' && request.path.startsWith('/pay/')",
                "request.method == 'POST'",
                "!(request.method == 'GET')",
                "request.method != 'GET'",
                "request.path.matches('^/pay/[0-9]+$')",
                "request.body.id == 1 || request.method == 'GET'",
                "request.method == 'GET' ? false : true",
                "request.method in ['POST', 'PUT']",
                "size(request.segments) == 2 && request.segments[0] == 'pay'",
                "request.segments[7] == 'x' || request.method == 'POST'",
                "request.segments[1] != 'x'",
                "request.path.startsWith(request.method) || true",
                "request.body.id == 1",
                "['a'].exists(path, path == 'a')",
                "request.method == request.path || true",
                "has(request.path) && 'POST' == request.method"
            })
    void whenConditionCanBeTrue_thenItIsNotRuledOut(String source) throws ExpressionException {
        Expression expression = compiler.compile(ExpressionKind.REQUEST_MATCHER, source);

        assertThat(expression.isRuledOut(REQUEST)).isFalse();
        assertThat(expression.evaluate(Map.of("request", REQUEST))).isEqualTo(true);
    }
}
