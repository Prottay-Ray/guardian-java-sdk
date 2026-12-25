package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** An application with a flow in {@code MONITOR} answers every request like the same application without Guardian. */
class MonitorTest {

    private static final String JSON = "application/json";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String CHECK = "has(request.body.id) && request.body.id == context.id && 'x' in request.query";
    private static final String PART = "--b\r\nContent-Disposition: form-data; name=\"state\"\r\n\r\nb\r\n--b--\r\n";
    private static final int LARGE = 300_000;

    private static TestApplication monitored;
    private static TestApplication without;

    @BeforeAll
    static void startApplications() {
        monitored = TestApplication.start(List.of(
                flow(1).mode("MONITOR")
                        .stage(
                                "any",
                                "requestMatcher",
                                "true",
                                "requestValidator",
                                CHECK,
                                "responseValidator",
                                "response.body.id == 1 || response.headers['x-missing'] == 'a'")
                        .stage("end", "requestMatcher", "request.body.end")
                        .build(),
                flow(2).mode("MONITOR")
                        .stage("never")
                        .stage("all", "requestMatcher", "true")
                        .build(),
                flow(3).mode("MONITOR")
                        .stage("start", "requestMatcher", "true")
                        .stage("end")
                        .build()));
        without = TestApplication.start(List.of(), "guardian.enabled=false");
    }

    @AfterAll
    static void stopApplications() {
        monitored.close();
        without.close();
    }

    /** A request that an application could receive. */
    record Sent(String method, String path, String contentType, String body) {}

    static Stream<Sent> requestsToAllHandlers() {
        return Stream.of(
                        "bookings",
                        "payments",
                        "echo",
                        "status?status=503&state=x",
                        "exception",
                        "not-found",
                        "redirect",
                        "exception-after-output",
                        "writer",
                        "large?size=100",
                        "large?size=300000",
                        "callable",
                        "callable-exception",
                        "servlet-async",
                        "stream",
                        "events",
                        "missing",
                        "huge-context")
                .map(path -> new Sent("POST", "/" + path, JSON, "{\"id\": 1}"));
    }

    static Stream<Sent> requestsWithAnyBody() {
        return Stream.of(
                        "",
                        "null",
                        "[]",
                        "{\"id\": 1",
                        "{\"id\":1,\"id\":2}",
                        "{\"id\":" + "9".repeat(30) + "}",
                        "[".repeat(5_000),
                        "\"" + "x".repeat(LARGE) + "\"")
                .flatMap(body -> Stream.of(
                        new Sent("POST", "/echo", JSON, body),
                        new Sent("POST", "/payments", JSON, body),
                        new Sent("POST", "/echo", "text/plain", body),
                        new Sent("POST", "/echo", "nonsense", body)));
    }

    static Stream<Sent> unusualRequests() {
        return Stream.of(
                new Sent("POST", "/echo?a=1", FORM, "b=2&c=%C3%BC"),
                new Sent("POST", "/echo?a=%ZZ", FORM, "b=%ZZ&=&&"),
                new Sent("POST", "/echo", "multipart/form-data; boundary=b", "broken"),
                new Sent("POST", "/echo", "multipart/form-data", "broken"),
                new Sent("POST", "/status?status=200&state=a", "multipart/form-data; boundary=b", PART),
                new Sent("POST", "/echo", "application/json;charset=unknown", "{}"),
                new Sent("GET", "/echo", "", ""),
                new Sent("HEAD", "/echo", "", ""),
                new Sent("OPTIONS", "/echo", "", ""),
                new Sent("POST", "/echo;a=b/", JSON, "{}"),
                new Sent("POST", "//echo", JSON, "{}"));
    }

    @ParameterizedTest
    @MethodSource({"requestsToAllHandlers", "requestsWithAnyBody", "unusualRequests"})
    void whenFlowIsMonitored_thenResponseIsTheSame(Sent sent) {
        // An invalid URL does not get past the client otherwise.
        String path = sent.path().replace("%ZZ", "%25ZZ");
        byte[] body = sent.body().getBytes(StandardCharsets.UTF_8);
        Browser browser = monitored.newBrowser();
        browser.cookies().put("__Host-guardian-1", "garbage");
        browser.cookies().put("__Host-guardian-2", "a.b.c.d.e");

        HttpResponse<String> actual = browser.send(sent.method(), path, sent.contentType(), body);
        HttpResponse<String> repeated = browser.send(sent.method(), path, sent.contentType(), body);

        HttpResponse<String> expected = without.newBrowser().send(sent.method(), path, sent.contentType(), body);
        for (HttpResponse<String> response : List.of(actual, repeated)) {
            assertThat(response.statusCode()).isEqualTo(expected.statusCode());
            assertThat(withoutDifferences(response)).isEqualTo(withoutDifferences(expected));
            assertThat(response.headers().firstValue("Content-Type"))
                    .isEqualTo(expected.headers().firstValue("Content-Type"));
        }
    }

    // The time of an error, the port, and what the context returns differ on purpose.
    private static String withoutDifferences(HttpResponse<String> response) {
        return response.body()
                .replaceAll("\"timestamp\":\"[^\"]*\"", "")
                .replaceAll("\"paid\":[0-9]+|\"flows\":\\[[^]]*]", "");
    }

    @Test
    void whenGuardianIsSwitchedOff_thenContextIsEmptyAndHarmless() {
        Browser browser = without.newBrowser();

        assertThat(browser.post("/bookings").statusCode()).isEqualTo(200);
        assertThat(browser.post("/payments").body()).contains("\"paid\":0", "\"flows\":[]");
        assertThat(browser.cookies()).isEmpty();
    }
}
