package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Whether a stage is done, for every way in which an application can answer. */
class ResponseTest {

    private static final int LIMIT = 256 * 1024;
    private static final List<String> PATHS = List.of(
            "status",
            "exception",
            "exception-after-output",
            "not-found",
            "redirect",
            "writer",
            "large",
            "callable",
            "callable-exception",
            "servlet-async",
            "stream",
            "events-on-demand");
    private static final String IS_PAID = "response.body.state == 'paid'";
    private static final String LOCATION = "response.statusCode == 302 && response.headers.location.contains('a=b')";

    private static TestApplication application;

    private final Browser browser = application.newBrowser();

    @BeforeAll
    static void startApplication() {
        List<SampleFlow> flows = new ArrayList<>();
        for (String path : PATHS) {
            flows.add(unchecked(flows.size() + 1, path));
        }
        flows.add(checked(20, "status", IS_PAID));
        flows.add(checked(21, "large", IS_PAID));
        flows.add(checked(22, "redirect", LOCATION));
        application = TestApplication.start(flows);
    }

    private static SampleFlow unchecked(long id, String path) {
        return flow(id).sharingRequests()
                .stage(path, "requestMatcher", matcher(path) + " && !('checked' in request.query)")
                .stage("payments")
                .build();
    }

    private static SampleFlow checked(long id, String path, String responseCheck) {
        return flow(id).sharingRequests()
                .stage(
                        path,
                        "requestMatcher",
                        matcher(path) + " && 'checked' in request.query",
                        "responseValidator",
                        responseCheck)
                .stage("payments")
                .build();
    }

    private static String matcher(String path) {
        return "request.path == '/" + path + "'";
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @ParameterizedTest
    @CsvSource({
        "/status?status=200&state=x, 200, true, '{\"state\":\"x\"}'",
        "/status?status=399&state=x, 399, true, '{\"state\":\"x\"}'",
        "/status?status=400&state=x, 400, false, '{\"state\":\"x\"}'",
        "/status?status=200&state=paid&checked, 200, true, '{\"state\":\"paid\"}'",
        "/status?status=500&state=paid&checked, 500, true, '{\"state\":\"paid\"}'",
        "/status?status=200&state=declined&checked, 200, false, '{\"state\":\"declined\"}'",
        "/redirect, 302, true, ''",
        "/redirect?checked, 302, true, ''",
        "/writer, 200, true, grüße!",
        "/callable, 200, true, '{\"async\":true}'",
        "/servlet-async, 200, true, from another thread",
        "/stream, 200, true, aaa",
        "/exception, 500, false, ",
        "/exception-after-output, 500, false, ",
        "/callable-exception, 500, false, ",
        "/not-found, 404, false, "
    })
    void whenHandlerAnswers_thenClientGetsItAndOnlySuccessMovesTheRun(
            String path, int status, boolean isDone, String body) {
        HttpResponse<String> response = browser.post(path);

        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(browser.cookies()).hasSize(isDone ? 1 : 0);
        if (body != null) {
            assertThat(response.body()).isEqualTo(body);
        }
        assertThat(response.body()).doesNotContain("half of it");
    }

    @Test
    void whenApplicationRedirects_thenLocationIsKept() {
        assertThat(browser.post("/redirect").headers().firstValue("Location").orElseThrow())
                .endsWith("/elsewhere?a=b");
    }

    @ParameterizedTest
    @CsvSource({"0, true", "262144, true", "262145, true", "3000000, true"})
    void whenResponseIsLarge_thenAllOfItArrivesAndStageIsDone(int size, boolean isDone) {
        HttpResponse<String> response = browser.post("/large?size=" + size);

        assertThat(response.body()).hasSize(size);
        assertThat(browser.cookies()).hasSize(isDone ? 1 : 0);
    }

    @Test
    void whenResponseCheckReadsTooLargeBody_thenStageIsNotDone() {
        assertThat(browser.post("/large?checked&size=" + (LIMIT + 1)).body()).hasSize(LIMIT + 1);

        assertThat(browser.cookies()).isEmpty();
    }

    @Test
    void whenResponseIsEventStream_thenEventsAreNotHeldBack() {
        // The second event is only sent after the first one arrived.
        HttpResponse<Stream<String>> response = browser.open("/events-on-demand");
        assertThat(response.headers().firstValue("Set-Cookie")).isPresent();

        browser.post("/next-event");

        assertThat(response.body().filter(line -> !line.isEmpty()).map(line -> line.replace(" ", "")))
                .containsExactly("data:one", "data:two");
    }

    @Test
    void whenAsynchronousHandlerStoresContext_thenItIsKept() {
        browser.post("/callable");

        assertThat(browser.post("/payments").body()).contains("\"paid\":43");
    }
}
