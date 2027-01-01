package io.github.prottayray.guardian.spring.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.spring.Browser;
import io.github.prottayray.guardian.spring.TestApplication;
import jakarta.servlet.Filter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;

// The table of decision 6, with the requests that a real server receives.
class ServletValuesTest {

    private static final String JSON = "application/json";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final int LIMIT = 1_000;
    private static final Map<String, Object> SEEN = new HashMap<>();

    private static TestApplication application;

    private final Browser browser = application.newBrowser();

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(List.of(), Recorder.class, "server.servlet.context-path=/shop");
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @ParameterizedTest
    @CsvSource({
        "/payments, /payments",
        "/payments?x=1, /payments",
        "/payments/, /payments",
        "/%70ayments, /payments",
        "/payments;a=b, /payments",
        "/pay/7;a=b, /pay/7",
        "/pay/7;a=b/x, /pay/7/x",
        "/pay/gr%C3%BC%C3%9Fe, /pay/grüße",
        "//payments, /payments",
        "/PAYMENTS, /PAYMENTS",
        "/, /"
    })
    void whenPathIsWrittenInAnotherWay_thenExpressionsSeeWhatSpringSees(String sent, String seen) {
        assertThat(send("POST", sent, JSON, "").get("path")).isEqualTo(seen);
    }

    // Without a server, because Tomcat refuses some of these requests. An application can allow them.
    @ParameterizedTest
    @MethodSource("examplesOfPaths")
    void whenPathIsInTheSharedExamples_thenPathAndSegmentsAreAsThere(
            String target, @Nullable String path, @Nullable List<String> segments) {
        MockHttpServletRequest sent = new MockHttpServletRequest("GET", "/shop" + target.split("\\?")[0]);
        sent.setContextPath("/shop");
        Map<String, ?> values = ServletValues.of(new GuardedServletRequest(sent, LIMIT), "guardian-", Caller.notAsked())
                .values();

        if (path == null) {
            assertThatThrownBy(() -> values.get("path")).isInstanceOf(UnreadableValueException.class);
            assertThatThrownBy(() -> values.get("segments")).isInstanceOf(UnreadableValueException.class);
        } else {
            assertThat(values.get("path")).isEqualTo(path);
            assertThat(values.get("segments")).isEqualTo(segments);
        }
    }

    // The file is a copy of the one in guardian-server, which tests against it too.
    static Stream<Arguments> examplesOfPaths() throws IOException, JsonException {
        try (InputStream file = ServletValuesTest.class.getResourceAsStream("/path-examples.json")) {
            Map<?, ?> content = (Map<?, ?>) JsonReader.read(file.readAllBytes());
            return ((List<?>) content.get("paths"))
                    .stream()
                            .map(Map.class::cast)
                            .map(row -> Arguments.of(row.get("target"), row.get("path"), row.get("segments")));
        }
    }

    // As with chunked encoding. Then only reading shows how large the body is.
    @Test
    void whenBodyIsTooLargeAndDoesNotSaySo_thenItHasNoValueAndHandlerStillGetsAllOfIt() throws IOException {
        byte[] body = "x".repeat(LIMIT * 3).getBytes(StandardCharsets.UTF_8);
        MockHttpServletRequest sent = new MockHttpServletRequest("POST", "/payments") {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        sent.setContentType(JSON);
        sent.setContent(body);
        GuardedServletRequest request = new GuardedServletRequest(sent, LIMIT);
        Map<String, ?> values =
                ServletValues.of(request, "guardian-", Caller.notAsked()).values();

        assertThatThrownBy(() -> values.get("body"))
                .isInstanceOf(UnreadableValueException.class)
                .hasMessage("TOO_LARGE");

        assertThat(request.getInputStream().readAllBytes()).isEqualTo(body);
    }

    @ParameterizedTest
    @CsvSource({"HEAD, GET", "GET, GET", "POST, POST", "PATCH, PATCH"})
    void whenMethodIsHead_thenItAppearsAsGet(String sent, String seen) {
        assertThat(send(sent, "/x", "", "").get("method")).isEqualTo(seen);
    }

    @Test
    void whenHeaderIsRepeated_thenValuesAreJoined() {
        browser.send("POST", "/shop/x", JSON, new byte[0], "X-Tag", "a", "X-Tag", "b");

        assertThat((Map<?, ?>) SEEN.get("headers")).satisfies(headers -> {
            assertThat(headers.get("x-tag")).isEqualTo("a, b");
            assertThat(headers.get("content-type")).isEqualTo(JSON);
        });
    }

    @Test
    void whenParametersAreInQueryAndForm_thenBothAreSeen() {
        Map<String, Object> values = send("POST", "/x?a=1&b=%C3%BC&c", FORM, "a=2&d=3");

        Map<String, String> expected = Map.of("a", "1,2", "b", "ü", "c", "", "d", "3");
        assertThat(values.get("query")).isEqualTo(expected);
        assertThat(values.get("body")).isEqualTo(expected);
    }

    @Test
    void whenBodyIsMultipart_thenItsFieldsAreInQueryAndBodyIsAnError() {
        Map<String, Object> values = send(
                "POST",
                "/x?a=1",
                "multipart/form-data; boundary=b",
                "--b\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n3\r\n--b--\r\n");

        assertThat(values.get("query")).isEqualTo(Map.of("a", "3,1"));
        assertThat(values.get("body")).isInstanceOf(UnreadableValueException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {JSON, "application/json;charset=UTF-8", "application/vnd.shop+json", "APPLICATION/JSON"})
    void whenBodyIsJson_thenItIsRead(String contentType) {
        assertThat(send("POST", "/x", contentType, "{\"id\": 5, \"price\": 5.5}")
                        .get("body"))
                .isEqualTo(Map.of("id", 5L, "price", 5.5));
    }

    @ParameterizedTest
    @CsvSource({
        "UTF-16BE, application/json",
        "UTF-16LE, application/json;charset=UTF-16LE",
        "ISO-8859-1," + " application/json;charset=ISO-8859-1"
    })
    void whenJsonHasAnotherEncoding_thenItIsReadLikeSpringDoes(String encoding, String contentType)
            throws java.io.UnsupportedEncodingException {
        browser.send("POST", "/shop/x", contentType, "{\"name\": \"ü\"}".getBytes(encoding));

        assertThat(SEEN.get("body")).isEqualTo(Map.of("name", "ü"));
    }

    @ParameterizedTest
    @ValueSource(strings = {JSON, "", "text/plain"})
    void whenThereIsNoBody_thenItIsAnEmptyMap(String contentType) {
        assertThat(send("POST", "/x", contentType, "").get("body")).isEqualTo(Map.of());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "application/json | {\"id\": 1, \"id\": 2}",
                "application/json | {\"id\": 1}{\"id\": 2}",
                "application/json | {\"id\": ",
                "text/plain | {\"id\": 1}",
                "nonsense | {\"id\": 1}",
                "'' | {\"id\": 1}"
            })
    void whenBodyCannotBeRead_thenItIsAnErrorAndNotEmpty(String contentType, String body) {
        assertThat(send("POST", "/x", contentType, body).get("body"))
                .isInstanceOf(UnreadableValueException.class)
                .hasToString(
                        "io.github.prottayray.guardian.core.internal.expression.UnreadableValueException: INVALID");
    }

    @ParameterizedTest
    @CsvSource({"998, false", "999, true"})
    void whenBodyIsLongerThanTheLimit_thenItIsTooLarge(int letters, boolean isTooLarge) {
        // Two characters are the quotes.
        Object body =
                send("POST", "/x", JSON, "\"" + "x".repeat(letters) + "\"").get("body");

        assertThat(body instanceof UnreadableValueException).isEqualTo(isTooLarge);
    }

    private Map<String, Object> send(String method, String path, String contentType, String body) {
        browser.send(method, "/shop" + path, contentType, body.getBytes(StandardCharsets.UTF_8));
        return SEEN;
    }

    @Configuration(proxyBeanMethods = false)
    static class Recorder {

        @Bean
        FilterRegistrationBean<Filter> recordingFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
                SEEN.clear();
                Map<String, ?> values = ServletValues.of(
                                new GuardedServletRequest((jakarta.servlet.http.HttpServletRequest) request, LIMIT),
                                "guardian-",
                                Caller.notAsked())
                        .values();
                for (String name : List.of("method", "path", "segments", "headers", "query", "body")) {
                    try {
                        SEEN.put(name, values.get(name));
                    } catch (UnreadableValueException exception) {
                        SEEN.put(name, exception);
                    }
                }
            });
            registration.setOrder(0);
            return registration;
        }
    }
}
