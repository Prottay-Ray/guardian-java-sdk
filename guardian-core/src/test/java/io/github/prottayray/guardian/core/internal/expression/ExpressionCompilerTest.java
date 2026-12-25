package io.github.prottayray.guardian.core.internal.expression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ExpressionCompilerTest {

    // guardian-server lists it as one that only the server refuses, but it would fill the memory of the application
    // too.
    private static final String LARGE_PATTERN = "request.path.matches('^/((x{1000}){1000}){1000}$')";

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

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "request.body.id == 1 && response.body.id == 1 | body",
                "has(request.query.id) | query",
                "request.body.ids.exists(id, id in request.query) | body query",
                "request['body'].id == 1 | body query",
                "request.path == '/x' && response.body.query == context.body | ''"
            })
    void whenBodyIsNeededLater_thenOnlyTheValuesThatCanComeFromItAreReadNow(String source, String expected)
            throws ExpressionException {
        Set<String> read = new TreeSet<>();
        Map<String, Supplier<?>> sources = new HashMap<>();
        for (String name : List.of("method", "path", "headers", "query", "body")) {
            sources.put(name, () -> {
                read.add(name);
                throw new UnreadableValueException(UnreadableValueException.Problem.INVALID);
            });
        }

        compiler.compile(ExpressionKind.RESPONSE_VALIDATOR, source).readBodyNow(new LazyValues(sources));

        assertThat(String.join(" ", read)).isEqualTo(expected);
    }

    /** The file is a copy of the one in guardian-server, which tests against it too. */
    @ParameterizedTest
    @ValueSource(strings = {"valid", "refusedOnlyByServer", "refused"})
    void whenServerDecidesAboutExpression_thenSdkAgrees(String list) throws IOException, JsonException {
        JsonObject examples;
        try (InputStream file = getClass().getResourceAsStream("/expression-examples.json")) {
            examples = JsonObject.read(file.readAllBytes());
        }

        assertThat(examples.required(list, JsonType.listOf(JsonType.OBJECT)))
                .isNotEmpty()
                .allSatisfy(example -> {
                    ExpressionKind kind = example.required("kind", JsonType.constantOf(ExpressionKind.class));
                    String source = example.required("expression", JsonType.TEXT);
                    if ("refused".equals(list) || LARGE_PATTERN.equals(source)) {
                        assertThatExceptionOfType(ExpressionException.class)
                                .as(source)
                                .isThrownBy(() -> compiler.compile(kind, source));
                    } else {
                        assertThat(compiler.compile(kind, source)).isNotNull();
                    }
                });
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

    @ParameterizedTest
    @ValueSource(
            strings = {
                "request.body.text.matches('(a?){1000}b')",
                "[request.body.text].all(x, request.body.list.all(y, !x.matches('(a|b)*c')))",
                "request.body.list.all(x, !request.body.text.contains('aaaaaaaaaaaaaaab'))",
                "request.body.list.all(x, request.body == request.body)",
                "request.body.list.exists(x, request.body.text.contains('b')) || true"
            })
    void whenExpressionReadsLargeTextTooOften_thenItEndsSoon(String source) throws ExpressionException {
        Expression expression = compiler.compile(ExpressionKind.REQUEST_MATCHER, source);
        Map<String, Object> body = Map.of("text", "a".repeat(256 * 1024), "list", Collections.nCopies(9_000, 1L));

        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> expression.evaluate(Map.of("request", Map.of("body", body))))
                .withMessage("The expression needs too much work for a value of this size");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "request.body.items.filter(i, i.id > 3).size() == 1996",
                "request.body.items.map(i, i.name).size() == 2000",
                "request.body.items.exists(i, i.name == 'none') == false",
                "request.body.note.matches('^[\\\\s\\\\S]*$')"
            })
    void whenLargeBodyIsReadOnce_thenItIsWithinTheLimit(String source) throws ExpressionException {
        List<Map<String, Object>> items = LongStream.range(0, 2_000)
                .mapToObj(id -> Map.<String, Object>of("id", id, "name", "x".repeat(100)))
                .toList();
        Map<String, Object> body = Map.of("items", items, "note", "x".repeat(256 * 1024));

        assertThat(compiler.compile(ExpressionKind.REQUEST_MATCHER, source)
                        .evaluate(Map.of("request", Map.of("body", body))))
                .isEqualTo(true);
    }

    @Test
    void whenPatternIsNotPartOfTheExpression_thenItIsRejected() {
        assertInvalid(ExpressionKind.REQUEST_MATCHER, "'a'.matches(request.body.pattern)", "must be a text in the");
        assertInvalid(ExpressionKind.REQUEST_MATCHER, "'a'.matches('(')", "error parsing regexp");
    }

    @Test
    void whenValueIsNull_thenItCanBeCompared() throws ExpressionException {
        Map<String, Object> body = new HashMap<>();
        body.put("id", null);
        Map<String, Object> request = Map.of("body", body);

        for (String source : List.of("request.body.id == null", "has(request.body.id)", "request.body != {'id': 1}")) {
            assertThat(compiler.compile(ExpressionKind.REQUEST_MATCHER, source).evaluate(Map.of("request", request)))
                    .as(source)
                    .isEqualTo(true);
        }
    }

    @Test
    void whenIntegerIsBeyondLimit_thenOnlyReadingItFails() throws ExpressionException {
        Map<String, Object> request = Map.of("body", Map.of("id", BigInteger.TWO.pow(64), "amount", 5L));

        assertThat(compiler.compile(ExpressionKind.REQUEST_MATCHER, "request.body.amount == 5.0")
                        .evaluate(Map.of("request", request)))
                .isEqualTo(true);
        Expression reading = compiler.compile(ExpressionKind.REQUEST_MATCHER, "request.body.id != 5");
        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> reading.evaluate(Map.of("request", request)))
                .withMessageContaining("a number that cannot be read");
    }

    private void assertInvalid(ExpressionKind kind, String source, String message) {
        assertThatExceptionOfType(ExpressionException.class)
                .isThrownBy(() -> compiler.compile(kind, source))
                .withMessageContaining(message);
    }
}
