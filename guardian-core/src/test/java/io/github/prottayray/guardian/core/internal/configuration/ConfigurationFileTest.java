package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.saved.SavedConfiguration;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        file = file(keyRing, SERVICE, "team-a");
    }

    @Test
    void whenConfigurationIsSaved_thenItIsLoadedCompletely() throws IOException, JsonException {
        assertThat(file.load()).isEmpty();
        SavedConfiguration first = configuration(NOW.minusSeconds(60));
        SavedConfiguration second = configuration(NOW);

        file.save(first);
        file.save(second);

        assertThat(file.load()).contains(second);
        try (var files = Files.list(directory)) {
            assertThat(files).containsExactly(path);
        }
    }

    @Test
    void whenAnyByteIsChanged_thenFileIsRefused() throws IOException, JsonException {
        file.save(configuration(NOW));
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
        file.save(configuration(NOW));
        String saved = Files.readString(path);

        for (int length : List.of(0, 10, saved.indexOf('\n'), saved.length() - 1)) {
            Files.writeString(path, saved.substring(0, length));
            assertThatIOException().isThrownBy(file::load);
        }
    }

    @Test
    void whenFileComesFromElsewhere_thenItIsRefused() throws IOException, JsonException {
        file.save(configuration(NOW));

        for (ConfigurationFile other : List.of(
                file(keyRing, "payment-service", "team-a"),
                file(keyRing, SERVICE, null),
                file(TestKeys.ring("k1"), SERVICE, "team-a"),
                file(TestKeys.ring("k2"), SERVICE, "team-a"))) {
            assertThatIOException().isThrownBy(other::load);
        }
    }

    @Test
    void whenCredentialIsNew_thenFlowsAreUsedButEnvironmentIsNotCertain() throws IOException, JsonException {
        file.save(configuration(NOW));

        SavedConfiguration saved = new ConfigurationFile(
                        path, new ConfigurationFormat(keyRing, SERVICE, "team-a", "43"))
                .load()
                .orElseThrow();

        assertThat(saved.isOfThisCredential()).isFalse();
        assertThat(saved.ofThisCredential()).isEqualTo(configuration(NOW));
    }

    // Its stages have contextWhitelist, which is now contextKeys. Without the list, they would keep every value.
    @Test
    void whenFileHasOldNameOfContextKeys_thenItIsRefusedAndReplaced() throws IOException, JsonException {
        SampleFlow flow = SampleFlow.of(1, 10);
        String oldVersion = flow.version().replace("contextKeys", "contextWhitelist");
        SavedConfiguration old = new SavedConfiguration(
                TestConfiguration.settings("team-a", flow),
                List.of(PackedJson.pack(TestConfiguration.json(oldVersion))),
                NOW,
                true);
        file.save(old);
        // The signature does not cover the name of the format, so this is a file as the old SDK wrote it.
        Files.writeString(
                path, Files.readString(path).replaceFirst("guardian-configuration-\\d+", "guardian-configuration-3"));

        assertThatIOException().isThrownBy(file::load).withMessageContaining("not written by this version of Guardian");

        file.save(configuration(NOW));
        assertThat(file.load()).contains(configuration(NOW));
    }

    private ConfigurationFile file(KeyRing keys, String service, String audienceId) {
        return new ConfigurationFile(path, new ConfigurationFormat(keys, service, audienceId, "42"));
    }

    private static SavedConfiguration configuration(Instant savedAt) throws JsonException {
        SampleFlow flow = SampleFlow.of(1, 10);
        return new SavedConfiguration(
                TestConfiguration.settings("team-a", flow),
                List.of(PackedJson.pack(TestConfiguration.json(flow.version()))),
                savedAt,
                true);
    }
}
