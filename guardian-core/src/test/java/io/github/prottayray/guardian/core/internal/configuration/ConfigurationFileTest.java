package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigurationFileTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    private static final String SERVICE = "booking-service";

    private final KeyRing keyRing = TestKeys.ring("k1");

    @TempDir
    private Path directory;

    private Path path;
    private ConfigurationFile file;

    @BeforeEach
    void createStore() {
        path = directory.resolve("guardian.json");
        file = new ConfigurationFile(path, keyRing, SERVICE, "team-a");
    }

    @Test
    void whenConfigurationIsSaved_thenItIsLoadedCompletely() throws IOException, JsonException {
        assertThat(file.load()).isEmpty();
        ConfigurationDocument document = document();

        file.save(document, NOW.minusSeconds(60));
        file.save(document, NOW);

        assertThat(file.load()).contains(new ConfigurationStore.Saved(document, NOW));
        try (var files = Files.list(directory)) {
            assertThat(files).containsExactly(path);
        }
    }

    @Test
    void whenAnyByteIsChanged_thenFileIsRefused() throws IOException, JsonException {
        file.save(document(), NOW);
        byte[] saved = Files.readAllBytes(path);

        for (int position = 0; position < saved.length; position++) {
            byte[] changed = saved.clone();
            changed[position] ^= 1;
            Files.write(path, changed);
            assertThatIOException().as("Position " + position).isThrownBy(file::load);
        }
    }

    @Test
    void whenFileIsEmptyOrCut_thenItIsRefused() throws IOException, JsonException {
        file.save(document(), NOW);
        String saved = Files.readString(path);

        for (int length : List.of(0, 10, saved.indexOf('\n'), saved.length() - 1)) {
            Files.writeString(path, saved.substring(0, length));
            assertThatIOException().isThrownBy(file::load);
        }
    }

    @Test
    void whenFileComesFromElsewhere_thenItIsRefused() throws IOException, JsonException {
        file.save(document(), NOW);

        for (ConfigurationFile other : List.of(
                new ConfigurationFile(path, keyRing, "payment-service", "team-a"),
                new ConfigurationFile(path, keyRing, SERVICE, null),
                new ConfigurationFile(path, TestKeys.ring("k1"), SERVICE, "team-a"),
                new ConfigurationFile(path, TestKeys.ring("k2"), SERVICE, "team-a"))) {
            assertThatIOException().isThrownBy(other::load);
        }
    }

    private static ConfigurationDocument document() throws JsonException {
        return new ConfigurationDocument(
                "snapshot",
                json("{\"id\": 1, \"name\": \"Development\", \"type\": \"DEVELOPMENT\"}"),
                "team-a",
                List.of(json(SampleFlow.of(1, 10).json())),
                Duration.ofMillis(-1_500));
    }

    private static JsonObject json(String text) throws JsonException {
        return JsonObject.read(text.getBytes(StandardCharsets.UTF_8));
    }
}
