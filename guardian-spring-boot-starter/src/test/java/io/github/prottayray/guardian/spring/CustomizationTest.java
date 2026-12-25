package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What properties and beans of an application change. */
@ExtendWith(OutputCaptureExtension.class)
class CustomizationTest {

    private static final List<SampleFlow> FLOWS = List.of(flow(1).stage("bookings")
            .stage("payments", "requestValidator", "request.body.id == 1")
            .build());

    @Test
    void whenApplicationHasItsOwnHandler_thenItAnswersBlockedRequests() {
        try (TestApplication application = TestApplication.start(FLOWS, OwnHandler.class)) {
            HttpResponse<String> response = application.newBrowser().post("/payments");

            assertThat(response.statusCode()).isEqualTo(409);
            assertThat(response.body()).isEqualTo("Sorry: FLOW_RUN_NOT_FOUND");
        }
    }

    @Test
    void whenBodyIsTooLargeToCheck_thenRequestIsBlockedWithStatus413() {
        try (TestApplication application = TestApplication.start(FLOWS, "guardian.body.max-request-size=1KB")) {
            Browser browser = application.newBrowser();
            browser.post("/bookings");

            HttpResponse<String> response = browser.post("/payments", "\"" + "x".repeat(1_024) + "\"");

            assertThat(response.statusCode()).isEqualTo(413);
            assertThat(response.body()).contains("FLOW_BODY_TOO_LARGE");
        }
    }

    @Test
    void whenCookiesAreNotSecure_thenTheyWorkOverPlainHttpAndLogWarns(CapturedOutput output) {
        try (TestApplication application = TestApplication.start(FLOWS, "guardian.cookie.secure=false")) {
            Browser browser = application.newBrowser();

            HttpResponse<String> booking = browser.post("/bookings");

            assertThat(booking.headers().firstValue("Set-Cookie").orElseThrow())
                    .startsWith("guardian-1=")
                    .doesNotContain("Secure");
            assertThat(browser.post("/payments", "{\"id\": 1}").statusCode()).isEqualTo(200);
            assertThat(output).contains("guardian.cookie.secure is false.");
        }
    }

    @Test
    void whenCookiesHaveDomain_thenPrefixAllowsItAndRemovalNamesItToo() {
        try (TestApplication application = TestApplication.start(FLOWS, "guardian.cookie.domain=example.com")) {
            Browser browser = application.newBrowser();

            HttpResponse<String> booking = browser.post("/bookings");
            HttpResponse<String> payment = browser.post("/payments", "{\"id\": 1}");

            assertThat(booking.headers().firstValue("Set-Cookie").orElseThrow())
                    .startsWith("__Secure-guardian-1=")
                    .contains("; Domain=example.com", "; Secure");
            assertThat(payment.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("Max-Age=0", "; Domain=example.com");
        }
    }

    @Test
    void whenServerIsDown_thenSavedConfigurationStillProtects(CapturedOutput output, @TempDir Path directory) {
        String key = "guardian.keys.k1=" + TestApplication.randomKey();
        String file = "guardian.configuration.file=" + directory.resolve("guardian.json");
        TestApplication.start(FLOWS, key, file).close();

        try (TestApplication application = TestApplication.start(
                FLOWS,
                key,
                file,
                "guardian.server-url=http://127.0.0.1:1",
                "guardian.configuration.startup-timeout=0s")) {
            assertThat(application.newBrowser().post("/payments").statusCode()).isEqualTo(409);
            assertThat(output).contains("Guardian uses the configuration that was saved in " + directory);
        }
    }

    @Test
    void whenStageNeedsRedis_thenLogSaysThatThisVersionCannotDoIt(CapturedOutput output) {
        SampleFlow server = new SampleFlow(FLOWS.get(0).json().replace("\"CLIENT\"", "\"SERVER\""));
        try (TestApplication application = TestApplication.start(List.of(server))) {
            assertThat(application.newBrowser().post("/bookings").statusCode()).isEqualTo(200);
            assertThat(output)
                    .contains("ERROR")
                    .containsPattern("Version 1 of flow \"Flow 1\" \\(flow 1\\) cannot be used\\..*SERVER");
        }
    }

    @Test
    void whenApplicationRuns_thenRedisIsNotOnTheClasspath() {
        ClassLoader loader = getClass().getClassLoader();

        assertThat(loader.getResource("io/lettuce/core/RedisClient.class")).isNull();
        assertThat(loader.getResource("org/springframework/data/redis/core/RedisTemplate.class"))
                .isNull();
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnHandler {

        @Bean
        BlockedRequestHandler blockedRequestHandler() {
            return (request, response, reason) -> response.getWriter().write("Sorry: " + reason);
        }
    }
}
