package io.github.prottayray.guardian.spring.test.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Reads the files with which guardian-server tests its own check of flows. Both have to refuse the same flows, so that
 * a file that works in a test can be imported, and an exported one can be tested.
 */
class FlowCheckExamplesTest {

    @TempDir
    Path directory;

    static Stream<Arguments> examples() throws IOException, JsonException {
        return ((List<?>) ((Map<?, ?>) read("/flow-check-examples.json")).get("examples"))
                .stream()
                        .map(Map.class::cast)
                        // The server alone decides about these, and an SDK may do either.
                        .filter(example -> !Boolean.TRUE.equals(example.get("refusedOnlyByServer")))
                        .map(example -> Arguments.of(example.get("case"), example));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("examples")
    void whenServerDecidesAboutFlow_thenItsFileIsAcceptedOrRefusedToo(String name, Map<?, ?> example)
            throws IOException {
        Object flow = example.get("flow");
        Path file = Files.write(directory.resolve("flow.json"), JsonWriter.write(flow));
        boolean isRefused = !((List<?>) example.get("errors")).isEmpty();

        boolean isRefusedHere = servicesOf(flow).anyMatch(service -> isRefused(file, service));

        assertThat(isRefusedHere).isEqualTo(isRefused);
    }

    @Test
    void whenServerExportsFlow_thenItsFileCanBeUsed() throws IOException, JsonException {
        Object flow = read("/flow-file-example.json");
        Path file = Files.write(directory.resolve("flow.json"), JsonWriter.write(flow));

        assertThat(servicesOf(flow)).isNotEmpty().noneMatch(service -> isRefused(file, service));
        assertThat(Files.readString(Path.of("../docs/flow-file.md")))
                .as("the example in the documentation is the one of the server")
                .contains("```json\n" + text("/flow-file-example.json").strip() + "\n```");
    }

    /** Expressions are only compiled when an application starts. */
    private static boolean isRefused(Path file, String service) {
        Throwable problem = catchThrowable(
                () -> new ExampleApplication(List.of(file.toUri().toString()), service, InstantSource.system(), null)
                        .close());
        if (problem != null) {
            assertThat(problem).hasStackTraceContaining("flow.json cannot be used:");
        }
        return problem != null;
    }

    private static Stream<String> servicesOf(Object flow) {
        TreeSet<String> services = new TreeSet<>();
        for (Object stage : (List<?>) ((Map<?, ?>) flow).get("stages")) {
            services.add((String) ((Map<?, ?>) stage).get("service"));
        }
        return services.stream();
    }

    private static Object read(String name) throws IOException, JsonException {
        try (InputStream file = FlowCheckExamplesTest.class.getResourceAsStream(name)) {
            return JsonReader.read(file.readAllBytes());
        }
    }

    private static String text(String name) throws IOException {
        try (InputStream file = FlowCheckExamplesTest.class.getResourceAsStream(name)) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
