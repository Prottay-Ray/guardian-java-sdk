package io.github.prottayray.guardian.spring.internal;

import static io.github.prottayray.guardian.spring.internal.ExampleFile.list;
import static io.github.prottayray.guardian.spring.internal.ExampleFile.map;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.spring.Browser;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.TestApplication;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Sends the requests of {@code flow-examples.json} to a real server with the real filter. Only the clock, Redis and
 * the choice of the flow belong to the test.
 */
class FlowExamplesTest {

    private static final ExampleFile FILE = new ExampleFile();
    private static final ExampleWorld WORLD = new ExampleWorld();
    private static final int BLOCKED = 409;
    private static final Map<String, Object> SEEN = new LinkedHashMap<>();

    private static TestApplication application;
    private static ConfigurationSource flows;
    private static Map<String, Object> response;
    private static Map<String, Object> stores;

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(FILE.flows(), HandlerForExamples.class, "guardian.cookie.secure=false");
        flows = application.bean("guardianConfigurationRefresher", ConfigurationSource.class);
        assertThat(flows.current().orElseThrow().unusableVersions()).isEmpty();
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @TestFactory
    Stream<DynamicTest> whenRequestIsRead_thenExpressionsSeeWhatTheFileSays() {
        return FILE.requests().stream()
                .map(example -> DynamicTest.dynamicTest((String) example.get("name"), () -> {
                    WORLD.use(flows, 0);
                    prepare(FILE.withDefaults("step", Map.of()));
                    send(application.newBrowser(), example.get("request"));
                    map(example.get("sees")).forEach(FlowExamplesTest::assertSeen);
                }));
    }

    private static void assertSeen(String name, Object expected) {
        Object actual = SEEN.get(name);
        if ("headers".equals(name)) {
            assertThat(map(actual)).containsAllEntriesOf(map(expected));
        } else {
            assertThat(actual).as(name).isEqualTo(expected);
        }
    }

    @TestFactory
    Stream<DynamicTest> whenStepsFollowEachOther_thenOutcomesAreThoseOfTheFile() {
        List<Map<String, Object>> cases = FILE.cases();
        return Stream.iterate(0, index -> index < cases.size(), index -> index + 1)
                .map(index -> DynamicTest.dynamicTest((String) cases.get(index).get("name"), () -> {
                    WORLD.use(flows, index + 1);
                    walk(cases.get(index));
                }));
    }

    private void walk(Map<String, Object> example) throws RunLockException {
        Browser browser = application.newBrowser();
        if (example.containsKey("startAfter")) {
            Map<String, Object> start = map(example.get("startAfter"));
            CookieChange cookie = WORLD.startAfter((String) start.get("stageKey"), map(start.get("context")));
            browser.cookies().put(cookie.name(), cookie.value());
        }
        int number = 0;
        for (Map<String, Object> given : list(example.get("steps"))) {
            number++;
            Map<String, Object> step = FILE.withDefaults("step", given);
            WORLD.waitFor((Long) step.get("afterMs"));
            prepare(step);
            boolean sendsCookie = Boolean.TRUE.equals(step.get("sendsCookie"));
            send(sendsCookie ? browser : application.newBrowser(), step.get("request"));

            Map<String, Object> expected = FILE.withDefaults("expected", step.get("expected"));
            Map<String, Object> actual = new LinkedHashMap<>(WORLD.outcome);
            if (expected.containsKey("runAfter")) {
                actual.put("runAfter", WORLD.run(browser.cookies()));
            }
            assertThat(actual).as("step " + number).isEqualTo(expected);
        }
    }

    private static void prepare(Map<String, Object> step) {
        response = map(step.get("response"));
        stores = map(step.get("stores"));
        WORLD.outcome.clear();
        WORLD.outcome.putAll(FILE.withDefaults("expected", Map.of("outcome", "NO_STAGE")));
    }

    private static void send(Browser browser, Object example) {
        Map<String, Object> request = FILE.withDefaults("request", example);
        List<String> headers = new ArrayList<>();
        list(request.get("headers")).forEach(header -> {
            headers.add((String) header.get("name"));
            headers.add((String) header.get("value"));
        });
        HttpResponse<String> answer = browser.send(
                (String) request.get("method"),
                (String) request.get("target"),
                "",
                ((String) request.get("body")).getBytes(StandardCharsets.UTF_8),
                headers.toArray(String[]::new));
        if (answer.statusCode() == BLOCKED) {
            WORLD.outcome.put("blockedReason", answer.body().replaceFirst("(?s).*\"code\":\"(\\w+)\".*", "$1"));
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class HandlerForExamples {

        @Bean
        static BeanPostProcessor guardForExamples() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return bean instanceof FlowGuard ? WORLD.guard : bean;
                }
            };
        }

        @Bean
        FilterRegistrationBean<Filter> handler(FlowContext context) {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, answer, chain) -> {
                read(ServletValues.of(
                                new GuardedServletRequest((HttpServletRequest) request, 1_000),
                                "guardian-",
                                Caller.notAsked())
                        .values());
                stores.forEach(context::put);
                HttpServletResponse http = (HttpServletResponse) answer;
                http.setStatus(((Long) response.get("status")).intValue());
                list(response.get("headers"))
                        .forEach(header -> http.setHeader((String) header.get("name"), (String) header.get("value")));
                http.getWriter().write((String) response.get("body"));
            });
            registration.setOrder(0);
            return registration;
        }

        // At once, because a server forgets a request when it has answered it.
        private static void read(Map<String, ?> values) {
            for (String name : List.of("method", "path", "headers", "query", "body")) {
                try {
                    SEEN.put(name, values.get(name));
                } catch (UnreadableValueException exception) {
                    SEEN.put(name, "UNREADABLE");
                }
            }
        }
    }
}
