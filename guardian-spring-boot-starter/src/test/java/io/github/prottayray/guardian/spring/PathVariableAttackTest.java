package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.SpringBootVersion;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spring reads more texts as a number or a UUID than those that a program writes. A matcher that only knows the usual
 * ones leaves the others alone, and they reach the handler without the stage before it. This is why the documents
 * recommend {@code [^/]+} for a part of a path that changes.
 */
class PathVariableAttackTest {

    private static final String ANY_PART = "[^/]+";
    private static final String DIGITS = "[0-9]+";
    private static final String UUID_AS_WRITTEN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String USUAL_UUID = "0000000a-0000-0000-0000-000000000001";

    private static TestApplication application;

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(
                List.of(
                        flow(1).stage("start")
                                .stage("narrow number", "requestMatcher", matcher("/narrow/numbers/", DIGITS))
                                .build(),
                        flow(2).stage("start")
                                .stage("narrow uuid", "requestMatcher", matcher("/narrow/uuids/", UUID_AS_WRITTEN))
                                .build(),
                        flow(3).stage("start")
                                .stage("wide number", "requestMatcher", matcher("/wide/numbers/", ANY_PART))
                                .build(),
                        flow(4).stage("start")
                                .stage("wide uuid", "requestMatcher", matcher("/wide/uuids/", ANY_PART))
                                .build()),
                Handlers.class);
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    private static String matcher(String start, String part) {
        return "request.path.matches('^" + start + part + "$')";
    }

    static Stream<String> unusualSpellings() {
        Stream<String> numbers = Stream.of(
                "+7",
                "-7",
                "0x7",
                "0X7",
                "-0x7",
                // #7
                "%237",
                "-%237",
                // White space: a space, a tab, line breaks, a separator, and spaces of Unicode
                "%207",
                "7%20",
                "1%202",
                "%097",
                "7%0A",
                "7%0D",
                "%1F7",
                "%E2%80%837",
                "%E3%80%807",
                // Digits of other scripts: Arabic, and those with the width of Chinese characters
                "%D9%A7",
                "%EF%BC%97");
        // Spring Boot 3.5 does not understand this one.
        Stream<String> newer = SpringBootVersion.getVersion().startsWith("3.") ? Stream.of() : Stream.of("+0x7");
        Stream<String> uuids = Stream.of("0000000A-0000-0000-0000-000000000001", "a-0-0-0-1", "%20" + USUAL_UUID);
        return Stream.concat(
                Stream.concat(numbers, newer).map(number -> "numbers/" + number), uuids.map(uuid -> "uuids/" + uuid));
    }

    @ParameterizedTest
    @MethodSource("unusualSpellings")
    void whenIdIsSpelledUnusually_thenOnlyMatcherForAnyPartBlocksIt(String path) {
        // Fits no stage, so the handler answers.
        assertThat(statusOf("/narrow/" + path)).isEqualTo(200);
        assertThat(statusOf("/wide/" + path)).isEqualTo(409);
    }

    @Test
    void whenIdIsSpelledAsUsual_thenBothMatchersBlockIt() {
        assertThat(Stream.of("/narrow/numbers/7", "/wide/numbers/7", "/narrow/uuids/" + USUAL_UUID)
                        .map(PathVariableAttackTest::statusOf))
                .containsOnly(409);
    }

    private static int statusOf(String path) {
        return application.newBrowser().post(path).statusCode();
    }

    @Configuration(proxyBeanMethods = false)
    @Import(RentalController.class)
    static class Handlers {}

    @RestController
    static class RentalController {

        @PostMapping({"/narrow/numbers/{id}", "/wide/numbers/{id}"})
        String number(@PathVariable("id") long id) {
            return "number " + id;
        }

        @PostMapping({"/narrow/uuids/{id}", "/wide/uuids/{id}"})
        String uuid(@PathVariable("id") UUID id) {
            return "uuid " + id;
        }
    }
}
