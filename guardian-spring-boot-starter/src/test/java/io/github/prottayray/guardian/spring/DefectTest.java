package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.SampleFlow;
import io.github.prottayray.guardian.spring.Saboteur.Kind;
import io.github.prottayray.guardian.spring.Saboteur.Step;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

// Whatever fails in Guardian, the application gets its request and the client gets the response.
@ExtendWith(OutputCaptureExtension.class)
class DefectTest {

    private static final String BODY = "{\"id\": 1}";
    // More than is held back.
    private static final int LARGE = 1_000_000;
    private static final List<String> MODES = List.of("ENFORCE", "MONITOR", "CONTEXT_ONLY", "NONE");
    private static final List<String> HANDLERS = List.of("echo", "large", "callable", "other-thread", "failing");
    private static TestApplication application;

    @BeforeAll
    static void start() {
        application = TestApplication.start(flows(), Broken.class);
    }

    @AfterAll
    static void stop() {
        application.close();
    }

    @AfterEach
    void repair() {
        Saboteur.repair();
    }

    // Each handler is the first stage of a flow, whose check reads the body.
    private static List<SampleFlow> flows() {
        List<SampleFlow> flows = new ArrayList<>();
        for (String mode : MODES.subList(0, 3)) {
            for (String handler : HANDLERS) {
                flows.add(flow(flows.size() + 1)
                        .mode(mode)
                        .stage(mode + "/" + handler, "requestValidator", "request.body.id == 1")
                        .stage(mode + "/after-" + handler)
                        .build());
            }
        }
        return flows;
    }

    static Stream<Arguments> stepsAndModes() {
        return Stream.of(Step.values()).flatMap(step -> MODES.stream().map(mode -> Arguments.of(step, mode)));
    }

    @ParameterizedTest
    @MethodSource("stepsAndModes")
    void whenStepFails_thenApplicationStillGetsRequestAndClientTheResponse(Step step, String mode) {
        for (Kind kind : Kind.values()) {
            HttpResponse<String> echo = send(step, kind, mode, "echo");
            if (step.isBlockedWhenEnforced && "ENFORCE".equals(mode)) {
                assertThat(echo.statusCode()).isEqualTo(503);
                assertThat(echo.body()).contains("FLOW_UNAVAILABLE");
                assertThat(Saboteur.HANDLED).hasValue(0);
                continue;
            }
            assertThat(echo.statusCode()).isEqualTo(201);
            assertThat(echo.body()).isEqualTo("Received " + BODY);
            assertThat(Saboteur.HANDLED).hasValue(1);
            assertThat(send(step, kind, mode, "large").body()).hasSize(LARGE);
            assertThat(send(step, kind, mode, "callable").body()).isEqualTo("later");
            assertThat(send(step, kind, mode, "other-thread").body()).isEqualTo("from another thread");
            assertThat(Saboteur.HANDLED).hasValue(1);
        }
    }

    @ParameterizedTest
    @MethodSource("stepsAndModes")
    void whenHandlerAndStepFail_thenExceptionOfTheApplicationIsNotHidden(Step step, String mode) {
        if (step.isBlockedWhenEnforced && "ENFORCE".equals(mode)) {
            return;
        }
        for (Kind kind : Kind.values()) {
            assertThat(send(step, kind, mode, "failing").statusCode()).isEqualTo(500);
            assertThat(Saboteur.HANDLED).hasValue(1);
            assertThat(Saboteur.passedOn()).hasMessage("This handler fails");
        }
    }

    // The run moves on all the same, because only the report about it is missing.
    @ParameterizedTest
    @EnumSource(names = {"ARRIVAL", "LISTENER", "TIMER"})
    void whenReportFails_thenProtectionGoesOn(Step step) {
        Saboteur.breakStep(step, Kind.LINKAGE);
        Browser user = application.newBrowser();

        assertThat(user.post("/ENFORCE/after-echo").statusCode()).isEqualTo(409);
        assertThat(user.post("/ENFORCE/echo", BODY).statusCode()).isEqualTo(201);
        assertThat(user.post("/ENFORCE/after-echo").statusCode()).isEqualTo(200);
    }

    // It comes back to the filter when its handler has done the work already.
    @Test
    void whenAsynchronousRequestPassedUnchecked_thenItIsNotBlockedAfterItsHandler() {
        HttpResponse<String> response = send(Step.CONFIGURATION, Kind.LINKAGE, "ENFORCE", "after-callable");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("later");
        assertThat(application.newBrowser().post("/ENFORCE/after-callable").statusCode())
                .isEqualTo(409);
    }

    // In an application of its own, whose log has no such line yet.
    @Test
    void whenRequestPassesUnchecked_thenLogAndMetricSaySo(CapturedOutput output) {
        try (TestApplication fresh = TestApplication.start(flows(), Broken.class)) {
            Saboteur.breakStep(Step.CONFIGURATION, Kind.LINKAGE);

            assertThat(fresh.newBrowser().post("/ENFORCE/echo", BODY).statusCode())
                    .isEqualTo(201);

            assertThat(registryOf(fresh)
                            .get("guardian.requests")
                            .tags("flow", "unknown", "result", "not_checked", "reason", "unavailable")
                            .counter()
                            .count())
                    .isEqualTo(1);
            assertThat(output).contains("A request was not checked and passed").contains("java.lang.NoSuchMethodError");
        }
    }

    @Test
    void whenCookieCannotBeSet_thenStageIsCountedAsNotSaved() {
        send(Step.SET_COOKIE, Kind.EXCEPTION, "MONITOR", "echo");

        assertThat(registryOf(application)
                        .get("guardian.stages")
                        .tags("stage", "MONITOR/echo", "result", "not_saved")
                        .counter()
                        .count())
                .isPositive();
    }

    // Otherwise a client could choose cookies or headers that let its request pass.
    @ParameterizedTest
    @EnumSource(names = {"COOKIES", "HEADERS"})
    void whenValueOfTheClientCannotBeRead_thenNoRequestPassesUnchecked(Step step) {
        try (TestApplication fresh = TestApplication.start(flows(), Broken.class)) {
            for (String mode : MODES) {
                for (Kind kind : Kind.values()) {
                    Saboteur.breakStep(step, kind);
                    fresh.newBrowser().post("/" + mode + "/echo", BODY);
                }
            }

            assertThat(registryOf(fresh)
                            .find("guardian.requests")
                            .tag("flow", "unknown")
                            .counter())
                    .isNull();
            assertThat(registryOf(fresh)
                            .get("guardian.requests")
                            .tags("stage", "unknown", "result", "would_block", "reason", "unavailable")
                            .counter()
                            .count())
                    .isEqualTo(Kind.values().length);
        }
    }

    private static MeterRegistry registryOf(TestApplication which) {
        return which.bean("brokenRegistry", MeterRegistry.class);
    }

    private static HttpResponse<String> send(Step step, Kind kind, String mode, String handler) {
        Saboteur.breakStep(step, kind);
        return application.newBrowser().post("/" + mode + "/" + handler, BODY);
    }

    @Configuration(proxyBeanMethods = false)
    @Import({Saboteur.Beans.class, Handlers.class})
    static class Broken {}

    @RestController
    static class Handlers {

        @PostMapping("/{mode}/echo")
        ResponseEntity<String> echo(@RequestBody String body) {
            Saboteur.HANDLED.incrementAndGet();
            return ResponseEntity.status(201).body("Received " + body);
        }

        @PostMapping("/{mode}/after-echo")
        String afterEcho() {
            return "Done";
        }

        @PostMapping("/{mode}/large")
        byte[] large() {
            Saboteur.HANDLED.incrementAndGet();
            return "x".repeat(LARGE).getBytes(StandardCharsets.UTF_8);
        }

        @PostMapping({"/{mode}/callable", "/{mode}/after-callable"})
        Callable<String> callable() {
            Saboteur.HANDLED.incrementAndGet();
            return () -> "later";
        }

        @PostMapping("/{mode}/other-thread")
        void otherThread(HttpServletRequest request) {
            Saboteur.HANDLED.incrementAndGet();
            AsyncContext context = request.startAsync();
            CompletableFuture.runAsync(() -> {
                try {
                    context.getResponse().getWriter().write("from another thread");
                } catch (IOException exception) {
                    throw new IllegalStateException(exception);
                } finally {
                    context.complete();
                }
            });
        }

        @PostMapping("/{mode}/failing")
        String fail() {
            Saboteur.HANDLED.incrementAndGet();
            throw new IllegalStateException("This handler fails");
        }
    }
}
