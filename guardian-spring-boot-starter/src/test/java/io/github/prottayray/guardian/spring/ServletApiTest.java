package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

// What handlers can do with the Servlet API, although Spring itself does not.
class ServletApiTest {

    private static final List<String> PATHS = List.of(
            "starts-twice",
            "dispatches-elsewhere",
            "uses-thread-of-server",
            "echoes-in-parts",
            "starts-again",
            "reads-text",
            "reads-field");
    private static final int MUCH = 200_000;

    private static TestApplication application;

    private final Browser browser = application.newBrowser();

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(
                PATHS.stream()
                        .map(path -> flow(PATHS.indexOf(path) + 1)
                                // The check reads the body before the handler does.
                                .stage(path, "requestValidator", "request.body.text != 'wrong'")
                                .stage("payments")
                                .build())
                        .toList(),
                Handlers.class);
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @ParameterizedTest
    @CsvSource({
        "/starts-twice, late",
        "/dispatches-elsewhere, from elsewhere",
        "/uses-thread-of-server, from the server",
        "/starts-again, new"
    })
    void whenHandlerAnswersLater_thenClientGetsItAndStageIsDone(String path, String body) {
        HttpResponse<String> response = browser.post(path, "{\"text\": \"right\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(body);
        assertThat(browser.cookies()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, MUCH})
    void whenHandlerReadsAndWritesWithoutWaiting_thenNothingIsLost(int size) {
        String json = "{\"text\": \"" + "x".repeat(size) + "\"}";

        assertThat(browser.post("/echoes-in-parts", json).body()).isEqualTo(json);

        assertThat(browser.cookies()).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({
        "/reads-text, application/json;charset=UTF-8, '{\"text\": \"grüße\"}', '{\"text\": \"grüße\"}'",
        "/reads-field, application/x-www-form-urlencoded, text=right&text=other, right"
    })
    void whenCheckHasReadTheBody_thenHandlerCanStillReadIt(String path, String type, String body, String answer) {
        HttpResponse<String> response = browser.send("POST", path, type, body.getBytes(StandardCharsets.UTF_8));

        assertThat(response.body()).isEqualTo(answer);
        assertThat(browser.cookies()).hasSize(1);
    }

    @Test
    void whenHandlerStartsItsResponseAgain_thenOldHeadersAreGone() {
        HttpResponse<String> response = browser.post("/starts-again", "{\"text\": \"right\"}");

        assertThat(response.headers().firstValue("X-Old")).isEmpty();
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/plain");
    }

    @RestController
    static class Handlers {

        @PostMapping("/starts-twice")
        void startTwice(HttpServletRequest request, HttpServletResponse response) {
            if (request.getDispatcherType() == DispatcherType.ASYNC) {
                // The listener of the first time hears of it, and answers when this one times out.
                request.startAsync(request, response).setTimeout(100);
                return;
            }
            AsyncContext context = request.startAsync();
            context.addListener(new LateAnswer(), request, response);
            context.dispatch();
        }

        @PostMapping("/dispatches-elsewhere")
        void dispatchElsewhere(HttpServletRequest request) {
            request.startAsync().dispatch("/elsewhere");
        }

        @PostMapping("/elsewhere")
        String answerFromElsewhere() {
            return "from elsewhere";
        }

        @PostMapping("/uses-thread-of-server")
        void useThreadOfServer(HttpServletRequest request, HttpServletResponse response) {
            AsyncContext context = request.startAsync(request, response);
            context.start(() -> {
                try {
                    context.getResponse().getWriter().write("from the server");
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
                context.complete();
            });
        }

        @PostMapping("/echoes-in-parts")
        void echoInParts(HttpServletRequest request, HttpServletResponse response) throws IOException {
            AsyncContext context = request.startAsync(request, response);
            request.getInputStream().setReadListener(new Echo(context, request.getInputStream()));
        }

        @PostMapping(path = "/reads-text", produces = "text/plain;charset=UTF-8")
        String readText(HttpServletRequest request) throws IOException {
            return request.getReader().readLine();
        }

        @PostMapping("/reads-field")
        String readField(HttpServletRequest request) {
            return request.getParameter("text");
        }

        @PostMapping("/starts-again")
        void startAgain(HttpServletResponse response) throws IOException {
            response.setHeader("X-Old", "old");
            response.setContentType("text/html;charset=ISO-8859-1");
            response.getWriter().write("old");
            response.reset();
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("new");
        }
    }

    // Follows the request, as the Servlet API wants it from a listener that is still needed.
    private static final class LateAnswer implements AsyncListener {

        @Override
        public void onStartAsync(AsyncEvent event) {
            event.getAsyncContext().addListener(this, event.getSuppliedRequest(), event.getSuppliedResponse());
        }

        @Override
        public void onTimeout(AsyncEvent event) throws IOException {
            event.getAsyncContext().getResponse().getOutputStream().write("late".getBytes(StandardCharsets.UTF_8));
            event.getAsyncContext().complete();
        }

        @Override
        public void onComplete(AsyncEvent event) {}

        @Override
        public void onError(AsyncEvent event) {}
    }

    private static final class Echo implements ReadListener, WriteListener {

        private final AsyncContext context;
        private final ServletInputStream input;
        private final ByteArrayOutputStream read = new ByteArrayOutputStream();
        private int written;

        Echo(AsyncContext context, ServletInputStream input) {
            this.context = context;
            this.input = input;
        }

        @Override
        public void onDataAvailable() throws IOException {
            byte[] part = new byte[1_000];
            while (input.isReady() && !input.isFinished()) {
                int count = input.read(part);
                read.write(part, 0, Math.max(0, count));
            }
        }

        @Override
        public void onAllDataRead() throws IOException {
            context.getResponse().getOutputStream().setWriteListener(this);
        }

        @Override
        public void onWritePossible() throws IOException {
            ServletOutputStream output = context.getResponse().getOutputStream();
            while (output.isReady()) {
                int count = Math.min(10_000, read.size() - written);
                if (count == 0) {
                    context.complete();
                    return;
                }
                output.write(read.toByteArray(), written, count);
                written += count;
            }
        }

        @Override
        public void onError(Throwable problem) {
            context.complete();
        }
    }
}
