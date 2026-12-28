package io.github.prottayray.guardian.spring.test.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.DefaultResourceLoader;

class FlowFilesTest {

    @TempDir
    Path directory;

    @Test
    void whenFileIsMissing_thenMessageSaysWhereItHasToBe() {
        assertThatThrownBy(() -> read(List.of("flows/none.json"), "payment-service"))
                .hasMessageContaining("The flow file flows/none.json in @GuardianFlows cannot be read")
                .hasMessageContaining("src/test/resources");
    }

    @Test
    void whenNoStageBelongsToApplication_thenMessageSaysWhereTheNameComesFrom() {
        assertThatThrownBy(() -> read(List.of("flows/booking.json"), "shop"))
                .hasMessageContaining("which is the service \"shop\"")
                .hasMessageContaining("[booking-service, payment-service]")
                .hasMessageContaining("spring.application.name");
    }

    @Test
    void whenTwoFilesHaveSameName_thenTheyCannotBeUsedTogether() {
        assertThatThrownBy(() -> read(List.of("flows/code.json", "classpath:flows/code.json"), "payment-service"))
                .hasMessageContaining("Another file has a flow with the same name \"Code\"");
    }

    // Every line changes one thing in a file that is valid.
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            "formatVersion": 1             | "formatVersion": 2                | formatVersion is 2
            "formatVersion": 1,            |                                   | formatVersion
            "ttlMs": 600000                | "ttl": 600000                     | unknown fields [ttl]
            "ttlMs": 600000                | "ttlMs": 600000, "contextWhitelist": [] | Stage "Send code" has the unknown fields [contextWhitelist]. Known are [contextKeys,
            "repeatMin": 2                 | "repeats": 2                      | unknown fields [repeats]
            "name": "Open"                 | "name": "Open", "type": "API"     | Stage "Open" has the unknown fields [type]
            "name": "Open"                 | "name": "Try code"                | Several stages have the name "Try code"
            "stageKey": "open"             | "stageKey": "try"                 | Several stages have the stageKey "try"
            "toStageKey": "open"           | "toStageKey": "closed"            | names the stageKey "closed"
            "resolutionPolicy": "INITIALIZE" | "resolutionPolicy": "COOKIE_ONLY" | needs the resolutionPolicy INITIALIZE
            "storagePolicy": "CLIENT",     |                                   | needs a storagePolicy and ttlMs
            "ttlMs": 600000                | "ttlMs": 86400001                 | between 1 and 86400000 with CLIENT
            "ttlMs": 300000                | "ttlMs": 2592000001               | between 1 and 2592000000 with SERVER
            "delayMinMs": 60000            | "delayMinMs": 2, "delayMaxMs": 1  | a delayMaxMs that is not below it
            "repeatMax": 3                 | "repeatMax": 1                    | a repeatMax that is not below it
            , {"fromStageKey": "try", "toStageKey": "open"} |                  | no connector leads
            """)
    void whenSomethingIsWrong_thenMessageNamesIt(String before, String after, String message) throws IOException {
        Path file = change("code.json", before, after == null ? "" : after);

        assertThatThrownBy(() -> read(List.of(file.toUri().toString()), "payment-service"))
                .hasMessageContaining("code.json cannot be used:")
                .hasMessageContaining(message);
    }

    @Test
    void whenExpressionDoesNotCompile_thenApplicationOfTestDoesNotStart() throws IOException {
        Path file = change("code.json", "request.path == '/opened'", "request.path ==");

        Throwable problem = catchThrowable(() -> new ExampleApplication(
                        List.of(file.toUri().toString()), "payment-service", InstantSource.system(), null)
                .close());

        assertThat(problem).hasMessageContaining("code.json cannot be used:").hasMessageContaining("Open");
    }

    private static void read(List<String> places, String serviceName) {
        assertThat(new FlowFiles(places, new DefaultResourceLoader(), serviceName).serviceName())
                .isEqualTo(serviceName);
    }

    private Path change(String name, String before, String after) throws IOException {
        // On one line, so that a change can span several.
        String content = contentOf(name).replaceAll("\\s*\\R\\s*", " ");
        assertThat(content).contains(before);
        return Files.writeString(directory.resolve(name), content.replace(before, after));
    }

    private static String contentOf(String name) {
        try (var stream = FlowFilesTest.class.getResourceAsStream("/flows/" + name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
