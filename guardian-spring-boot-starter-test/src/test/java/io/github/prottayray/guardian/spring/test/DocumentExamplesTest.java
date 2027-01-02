package io.github.prottayray.guardian.spring.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonReader;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/*
 * Keeps the examples in documents true, because readers copy them. Those for users are in the repository guardian, and
 * are only tested when GUARDIAN_SOURCE names its folder.
 */
@SpringBootTest(classes = Shop.class, properties = "spring.application.name=payment-service")
@UsesMockMvc
@GuardianFlows("flows/booking.json")
class DocumentExamplesTest {

    private static final Path README = Path.of("../README.md");
    private static final String GUARDIAN_SOURCE = "GUARDIAN_SOURCE";
    private static final Pattern CLASS_NAME = Pattern.compile("^class (\\w+)", Pattern.MULTILINE);
    private static final Pattern IMPORT_OF_BOOT_4 =
            Pattern.compile("^// With Spring Boot 4: (\\S+)\nimport \\S+;$", Pattern.MULTILINE);

    // What the documents say is "yours".
    private static final String TYPES_OF_THE_READER = """
            record NewBooking() {}
            record Booking(long id, long price) {}
            record Card() {}
            record Payment() {}
            record Order(String id) {}
            interface Bookings { Booking create(NewBooking request); }
            interface Payments { Payment pay(long bookingId, Card card); }
            interface Orders { java.util.Optional<Order> find(java.security.Principal customer, String bookingId); }
            interface Alerts { void send(String text); }
            """;

    // What surrounds an example that only shows methods.
    private static final String CONTROLLER = """
            import io.github.prottayray.guardian.spring.FlowContext;
            import org.springframework.web.bind.annotation.PostMapping;
            import org.springframework.web.bind.annotation.RequestBody;

            abstract class Example {
                FlowContext flowContext;
                Bookings bookings;
                Payments payments;

            %s
            }
            """;

    @Autowired
    MockMvc mvc;

    @TempDir
    Path directory;

    static Stream<Arguments> examples() throws IOException {
        Stream<Arguments> own = examplesIn(README, "java").stream().map(example -> Arguments.of("README.md", example));
        return Stream.concat(own, examplesForUsers().stream());
    }

    // Pieces of a class are left out, because they use types that only their page explains.
    private static List<Arguments> examplesForUsers() throws IOException {
        String guardian = System.getenv(GUARDIAN_SOURCE);
        if (guardian == null) {
            return List.of();
        }
        try (Stream<Path> documents = Files.walk(Path.of(guardian, "docs"))) {
            return documents
                    .filter(document -> document.toString().endsWith(".md"))
                    .sorted()
                    .flatMap(document -> examplesIn(document, "java").stream()
                            .filter(example -> CLASS_NAME.matcher(example).find())
                            .map(example -> Arguments.of(document.getFileName().toString(), example)))
                    .toList();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("examples")
    void whenReaderCopiesExample_thenItCompiles(String document, String example) throws IOException {
        String source = completed(example);
        Matcher name = CLASS_NAME.matcher(source.replace("abstract ", ""));
        assertThat(name.find()).isTrue();

        assertThat(problemsOf(name.group(1), source)).isEmpty();
    }

    @Test
    void whenExamplesAreCollected_thenReadmeHasSome() throws IOException {
        assertThat(examples().map(example -> example.get()[0])).contains("README.md");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = GUARDIAN_SOURCE, matches = ".+")
    void whenExamplesForUsersAreCollected_thenPagesOfTheSdkHaveSome() throws IOException {
        assertThat(examples().map(example -> example.get()[0]))
                .contains("context.md", "blocked-requests.md", "testing.md", "users.md", "metrics-and-logs.md");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = GUARDIAN_SOURCE, matches = ".+")
    void whenPaymentHasNoBooking_thenAnswerIsTheOneInTheReadme() throws Exception {
        byte[] answer = mvc.perform(post("/payments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        List<String> shown = examplesIn(Path.of(System.getenv(GUARDIAN_SOURCE), "README.md"), "json");

        assertThat(shown).hasSize(1);
        assertThat(read(shown.get(0).getBytes(StandardCharsets.UTF_8))).isEqualTo(read(answer));
    }

    private static String completed(String example) {
        if (CLASS_NAME.matcher(example).find()) {
            return SpringBootVersion.getVersion().startsWith("4.")
                    ? IMPORT_OF_BOOT_4.matcher(example).replaceAll("import $1;")
                    : example;
        }
        boolean hasMethods = example.startsWith("@");
        return CONTROLLER.formatted(hasMethods ? example : "void example(Booking booking) {\n" + example + "}");
    }

    private String problemsOf(String name, String source) throws IOException {
        Path example = Files.writeString(directory.resolve(name + ".java"), source);
        Path types = Files.writeString(directory.resolve("Types.java"), TYPES_OF_THE_READER);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        StringWriter problems = new StringWriter();
        List<String> options =
                List.of("-proc:none", "-classpath", System.getProperty("java.class.path"), "-d", directory.toString());
        boolean isCompiled = compiler.getTask(
                        problems,
                        null,
                        null,
                        options,
                        null,
                        compiler.getStandardFileManager(null, null, null).getJavaFileObjects(example, types))
                .call();
        return isCompiled ? "" : problems.toString();
    }

    private static List<String> examplesIn(Path document, String language) {
        Pattern block = Pattern.compile("^```" + language + "\n(.*?)^```$", Pattern.MULTILINE | Pattern.DOTALL);
        try {
            return block.matcher(Files.readString(document))
                    .results()
                    .map(match -> match.group(1))
                    .toList();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Map<?, ?> read(byte[] json) throws JsonException {
        return (Map<?, ?>) JsonReader.read(json);
    }
}
