package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.Connections;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What happens when this SDK cannot read what a flow does, for example because it has a mode of a newer version. */
class UnreadableSettingTest {

    private static final SampleFlow READABLE = SampleFlow.of(1, 10);
    private static final SampleFlow UNREADABLE = READABLE.with("enforcementMode", "\"STRICT\"");
    private static final SampleFlow OTHER = SampleFlow.of(2, 20);

    private static final KeyRing KEYS = TestKeys.ring("k1");

    @TempDir
    private Path directory;

    private FakeGuardianServer server;
    private ConfigurationLoader loader;

    @BeforeEach
    void startServer() throws IOException {
        server = FakeGuardianServer.start();
        startApplication();
    }

    @AfterEach
    void stopEverything() {
        loader.disconnect();
        server.close();
    }

    @Test
    void whenSettingCannotBeRead_thenFlowKeepsItsLastOneAndOthersGoOn() throws ConfigurationLoadException {
        publish(READABLE, OTHER);

        publish(UNREADABLE.with("enabled", "false"), OTHER.with("enabled", "false"));

        assertThat(flow(1)).hasValueSatisfying(flow -> {
            assertThat(flow.enabled()).isTrue();
            assertThat(flow.enforcementMode()).isEqualTo(EnforcementMode.ENFORCE);
        });
        assertThat(flow(2))
                .hasValueSatisfying(flow -> assertThat(flow.enabled()).isFalse());
        assertThat(current().unreadableSettings()).singleElement().satisfies(setting -> {
            assertThat(setting.flowName()).isEqualTo("Flow 1");
            assertThat(setting.publishedVersionId()).isEqualTo(SampleFlow.id(10));
            assertThat(setting.problem()).endsWith("enforcementMode has the unknown value STRICT");
            assertThat(setting.usesLastSetting()).isTrue();
        });
    }

    @Test
    void whenSettingCanBeReadAgain_thenFlowCanBeSwitchedOff() throws ConfigurationLoadException {
        publish(READABLE);
        publish(UNREADABLE);
        publish(UNREADABLE);

        publish(READABLE.with("enabled", "false"));

        assertThat(flow(1))
                .hasValueSatisfying(flow -> assertThat(flow.enabled()).isFalse());
        assertThat(current().unreadableSettings()).isEmpty();
    }

    @Test
    void whenThereWasNoReadableSetting_thenOnlyThisFlowIsNotThere() throws ConfigurationLoadException {
        publish(UNREADABLE, OTHER);

        assertThat(flow(1)).isEmpty();
        assertThat(flow(2)).isPresent();
        assertThat(current().unreadableSettings())
                .singleElement()
                .satisfies(setting -> assertThat(setting.usesLastSetting()).isFalse());
    }

    /** Another service can read the setting, so its runs can have the new version. */
    @Test
    void whenSettingWithNewVersionCannotBeRead_thenBothVersionsAreThere() throws ConfigurationLoadException {
        publish(READABLE);

        publish(SampleFlow.of(1, 11).with("enforcementMode", "\"STRICT\""));

        assertThat(flow(1).flatMap(flow -> flow.versionForNewRuns(Instant.now())))
                .hasValueSatisfying(version -> assertThat(version.number()).isEqualTo(10));
        assertThat(flow(1).flatMap(flow -> flow.version(SampleFlow.id(11)))).isPresent();
    }

    @Test
    void whenApplicationRestarts_thenLastSettingIsStillThere() throws ConfigurationLoadException {
        publish(READABLE);
        publish(UNREADABLE);

        // Whether guardian-server answers or not.
        startApplication();
        publish(UNREADABLE);
        assertThat(flow(1)).isPresent();

        startApplication();
        assertThat(loader.loadSaved()).isPresent();
        assertThat(flow(1)).isPresent();
        assertThat(current().unreadableSettings()).isEmpty();
        load();
        assertThat(current().unreadableSettings())
                .as("The start with saved flows does not hide that the newest setting cannot be read")
                .hasSize(1);
    }

    private void startApplication() {
        loader = new ConfigurationLoader(
                Connections.clientOf(server),
                List.of(new ConfigurationFile(
                        directory.resolve("guardian.json"),
                        new ConfigurationFormat(
                                KEYS, FakeGuardianServer.SERVICE_NAME, null, FakeGuardianServer.CREDENTIAL_ID))),
                false,
                Set.of(),
                Clock.systemUTC());
    }

    private void publish(SampleFlow... flows) throws ConfigurationLoadException {
        server.publish(flows);
        load();
    }

    private void load() throws ConfigurationLoadException {
        loader.load();
        loader.loadOlderVersions();
    }

    private Configuration current() {
        return loader.current().orElseThrow();
    }

    private Optional<Flow> flow(long id) {
        return current().flow(id);
    }
}
