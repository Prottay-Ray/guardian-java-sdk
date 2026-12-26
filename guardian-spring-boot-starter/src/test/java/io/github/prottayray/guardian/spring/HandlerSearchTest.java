package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.web.servlet.function.RequestPredicates.POST;
import static org.springframework.web.servlet.function.RouterFunctions.route;

import com.jayway.jsonpath.JsonPath;
import io.github.prottayray.guardian.fixture.SampleFlow;
import jakarta.servlet.http.HttpServlet;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Real applications of many kinds, and which stages of a flow they report as impossible. */
class HandlerSearchTest {

    private static final Duration LONG_ENOUGH_FOR_THREE_SEARCHES = Duration.ofSeconds(4);

    /** Each stage has the path of its name, and is a POST. */
    private static final List<String> STAGES = List.of(
            "trips", "trips/7/payment", "trips/7/refund", "gone", "api/trips", "shop/trips", "servlet/x", "filter/x");

    private static final String IMPOSSIBLE_WITH_TRIPS = "trips/7/refund gone api/trips shop/trips servlet/x filter/x";

    private static final String LAZY = "spring.main.lazy-initialization=true";
    private static final String HIDDEN_METHODS = "spring.mvc.hiddenmethod.filter.enabled=true";

    static Stream<Arguments> applications() {
        return Stream.of(
                Arguments.of("plain", Trips.class, List.of(), IMPOSSIBLE_WITH_TRIPS),
                Arguments.of(
                        "with a context path, which Guardian does not see",
                        Trips.class,
                        List.of("server.servlet.context-path=/shop"),
                        IMPOSSIBLE_WITH_TRIPS),
                Arguments.of(
                        "with a servlet path, which Guardian sees",
                        Trips.class,
                        List.of("spring.mvc.servlet.path=/api"),
                        "trips/7/refund gone shop/trips servlet/x filter/x"),
                Arguments.of(
                        "with a servlet and a filter of their own",
                        OtherServlets.class,
                        List.of(),
                        "trips trips/7/payment trips/7/refund gone api/trips shop/trips"),
                Arguments.of("with lazy beans", Trips.class, List.of(LAZY), IMPOSSIBLE_WITH_TRIPS),
                Arguments.of("with functional endpoints", Functions.class, List.of(), ""),
                Arguments.of("with a fallback servlet", Fallback.class, List.of("spring.mvc.servlet.path=/api"), ""),
                Arguments.of("with methods in forms", Trips.class, List.of(HIDDEN_METHODS), ""),
                Arguments.of("with a mapping of its own", OwnMapping.class, List.of(), ""));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("applications")
    void whenApplicationHasHandlers_thenOnlyImpossibleStagesAreReported(
            String name, Class<?> configuration, List<String> properties, String unhandled) {
        try (TestApplication application = start(configuration, properties)) {
            List<String> expected = unhandled.isEmpty() ? List.of() : List.of(unhandled.split(" "));

            waitForReport(application, expected);

            assertThat(application.reports()).isNotEmpty();
            assertThat(unhandled(application)).containsExactlyInAnyOrderElementsOf(expected);
        }
    }

    @Test
    void whenHandlerIsRegisteredLaterOrStageIsDone_thenReportIsCorrected() throws NoSuchMethodException {
        try (TestApplication application = start(Trips.class, List.of())) {
            waitUntil(application, "gone", true);

            application
                    .bean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class)
                    .registerMapping(RequestMappingInfo.paths("/gone").build(), new Later(), handlerOf(Later.class));

            waitUntil(application, "gone", false);
        }
    }

    /** Nothing listens on this port. */
    @Test
    void whenRedisIsConfiguredButDown_thenServerSideStorageIsReported() {
        try (TestApplication without = start(Trips.class, List.of());
                TestApplication with =
                        start(Trips.class, List.of("guardian.redis.host=127.0.0.1", "guardian.redis.port=1"))) {
            waitUntil(without, "gone", true);
            waitUntil(with, "gone", true);

            assertThat(without.reports()).allMatch(report -> report.contains("\"serverSideStorage\":null"));
            assertThat(with.reports()).allMatch(report -> report.contains("\"serverSideStorage\":\"REDIS\""));
        }
    }

    @Test
    void whenGuardianServerStops_thenApplicationWorksAndStopsAsBefore() {
        try (TestApplication application = start(Trips.class, List.of())) {
            waitUntil(application, "gone", true);
            application.stopServer();

            assertThat(application.newBrowser().post("/trips").statusCode()).isEqualTo(200);
        }
    }

    private static Method handlerOf(Class<?> type) throws NoSuchMethodException {
        return type.getDeclaredMethod("answer");
    }

    private static TestApplication start(Class<?> configuration, List<String> properties) {
        List<String> all = new ArrayList<>(properties);
        all.add("guardian.configuration.refresh-interval=1s");
        // Nothing but the start of a run, so that every request is allowed.
        SampleFlow[] flows = new SampleFlow[STAGES.size()];
        for (int number = 0; number < flows.length; number++) {
            flows[number] = flow(number + 1).stage(STAGES.get(number)).build();
        }
        return TestApplication.start(List.of(flows), configuration, all.toArray(String[]::new));
    }

    /** The first search only suspects, and the second one is sure. */
    private static void waitForReport(TestApplication application, List<String> expected) {
        if (expected.isEmpty()) {
            LockSupport.parkNanos(LONG_ENOUGH_FOR_THREE_SEARCHES.toNanos());
        } else {
            waitUntil(application, expected.get(0), true);
        }
    }

    private static void waitUntil(TestApplication application, String stage, boolean isReported) {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (unhandled(application).contains(stage) != isReported && System.nanoTime() < end) {
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        assertThat(unhandled(application).contains(stage)).isEqualTo(isReported);
    }

    private static List<String> unhandled(TestApplication application) {
        List<String> reports = application.reports();
        if (reports.isEmpty()) {
            return List.of();
        }
        List<String> versions = JsonPath.read(
                reports.get(reports.size() - 1), "$.versions[?(@.unhandledStageKeys.length() > 0)].flowVersionId");
        return versions.stream()
                .map(id -> STAGES.stream()
                        .filter(stage -> SampleFlow.id(STAGES.indexOf(stage) + 1L)
                                .toString()
                                .equals(id))
                        .findFirst()
                        .orElseThrow())
                .toList();
    }

    @RestController
    static class TripController {

        @PostMapping("/trips")
        void plan() {
            // Nothing to do.
        }

        @RequestMapping("/trips/{id}/payment")
        String pay(@PathVariable String id) {
            return id;
        }

        @DeleteMapping("/trips/{id}/refund")
        String refund(@PathVariable String id) {
            return id;
        }
    }

    static class Later {

        void answer() {
            // Nothing to do.
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Trips {

        @Bean
        TripController trips() {
            return new TripController();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class OtherServlets {

        @Bean
        ServletRegistrationBean<HttpServlet> servlet() {
            return new ServletRegistrationBean<>(new HttpServlet() {}, "/servlet/*");
        }

        @Bean
        FilterRegistrationBean<jakarta.servlet.Filter> filter() {
            FilterRegistrationBean<jakarta.servlet.Filter> filter =
                    new FilterRegistrationBean<>((request, response, chain) -> chain.doFilter(request, response));
            filter.addUrlPatterns("/filter/*");
            return filter;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Functions {

        @Bean
        RouterFunction<ServerResponse> functions() {
            return route(POST("/trips"), request -> ServerResponse.ok().build());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Fallback {

        @Bean
        ServletRegistrationBean<HttpServlet> servlet() {
            return new ServletRegistrationBean<>(new HttpServlet() {}, "/*");
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class OwnMapping {

        @Bean
        RequestMappingHandlerMapping ownMapping() {
            return new SpecialMapping();
        }
    }

    static class SpecialMapping extends RequestMappingHandlerMapping {}
}
