package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Somebody wants to keep the application busy, or to fill its memory or its log, through Guardian. */
@ExtendWith(OutputCaptureExtension.class)
class LoadAttackTest {

    private static final int THREADS = 5;
    private static final int STAGES = 40;
    private static final String JSON = "application/json";

    private static TestApplication application;

    private final Browser browser = application.newBrowser();

    @BeforeAll
    static void startApplication() {
        // All of them ask for the body of the same request.
        var byBody = flow(1).stage("start");
        for (int i = 0; i < STAGES; i++) {
            byBody.stage("kind-" + i, "requestMatcher", "request.path == '/pay' && request.body.kind == '" + i + "'");
        }
        application = TestApplication.start(
                List.of(
                        byBody.build(),
                        flow(2).stage("other-start").stage("other-end").build(),
                        flow(3).mode("MONITOR")
                                .stage("endless-lines")
                                .stage("x")
                                .build(),
                        flow(4).mode("MONITOR")
                                .stage("endless-events")
                                .stage("y")
                                .build()),
                Handlers.class,
                "server.tomcat.threads.max=" + THREADS);
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @Test
    void whenManyMatchersWantBrokenBody_thenItIsReadOnce() {
        byte[] body = ("[" + "0,".repeat(120_000) + "x").getBytes(StandardCharsets.US_ASCII);
        browser.send("POST", "/pay", JSON, body);

        long begin = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            assertThat(browser.send("POST", "/pay", JSON, body).statusCode()).isEqualTo(409);
        }

        // Once for each stage, it took more than 100 milliseconds for each request.
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(2));
    }

    /** Slow clients keep threads of the server busy, with and without Guardian. Everything else has to go on. */
    @Test
    void whenClientsSendTheirBodySlowly_thenOtherRequestsAreStillAnswered() throws IOException {
        URI address = URI.create(browser.address());
        List<Socket> slow = new ArrayList<>();
        try {
            for (int i = 0; i < THREADS - 1; i++) {
                Socket socket = new Socket(address.getHost(), address.getPort());
                slow.add(socket);
                socket.getOutputStream()
                        .write(("POST /pay HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\n"
                                        + "Content-Length: 1000\r\n\r\n{")
                                .getBytes(StandardCharsets.US_ASCII));
            }

            assertThat(browser.post("/other-start").statusCode()).isEqualTo(200);
            assertThat(browser.post("/other-end").statusCode()).isEqualTo(200);
        } finally {
            for (Socket socket : slow) {
                socket.close();
            }
        }
    }

    @Test
    void whenEverybodyInventsRequests_thenLogStaysShort(CapturedOutput output) {
        int before = output.getOut().length();

        IntStream.range(0, 500).parallel().forEach(i -> {
            Browser stranger = application.newBrowser();
            stranger.cookies().put("__Host-guardian-" + i % 3, "value-" + i);
            stranger.send("POST", "/other-end?" + i, JSON, ("{\"" + i + "\":" + i).getBytes(StandardCharsets.UTF_8));
        });

        assertThat(output.getOut().substring(before).lines()).hasSizeLessThan(60);
        assertThat(output.getOut().substring(before)).doesNotContain("value-");
    }

    /** The first line arrives although the response never ends. */
    @ParameterizedTest
    @ValueSource(strings = {"/endless-lines", "/endless-events"})
    void whenResponseNeverEnds_thenItsPartsStillArrive(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(browser.address() + path))
                .timeout(Duration.ofSeconds(10))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<Stream<String>> response =
                HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofLines());

        try (Stream<String> lines = response.body()) {
            assertThat(lines.findFirst()).contains("data:1");
        }
        assertThat(response.headers().firstValue("Set-Cookie")).isPresent();
    }

    @Configuration(proxyBeanMethods = false)
    @Import(EndlessController.class)
    static class Handlers {}

    @RestController
    static class EndlessController {

        @PostMapping({"/pay", "/other-start", "/other-end"})
        Map<String, String> answer() {
            return Map.of();
        }

        @PostMapping("/endless-lines")
        void sendLines(HttpServletResponse response) throws IOException {
            sendForever(response, "application/x-ndjson");
        }

        @PostMapping("/endless-events")
        void sendEvents(HttpServletResponse response) throws IOException {
            sendForever(response, "text/event-stream");
        }

        // It ends when the client is gone.
        private static void sendForever(HttpServletResponse response, String type) throws IOException {
            response.setContentType(type);
            while (true) {
                response.getOutputStream().write("data:1\n".getBytes(StandardCharsets.US_ASCII));
                response.flushBuffer();
                pause();
            }
        }

        private static void pause() {
            try {
                Thread.sleep(20);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
        }
    }
}
