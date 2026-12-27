package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** A configuration in memory, as other packages use it in their tests. */
public final class TestConfiguration implements ConfigurationSource {

    public final AtomicInteger askedForRefresh = new AtomicInteger();
    public boolean isUpToDate;
    private final ConfigurationCompiler compiler;
    private final LoadedVersions versions = new LoadedVersions(FakeGuardianServer.SERVICE_NAME);
    private Configuration current;
    private FlowSettings last;

    public TestConfiguration(SampleFlow... flows) {
        this(Clock.systemUTC());
        publish(flows);
    }

    /** The application has these IDs in {@code guardian.monitored-flows}. */
    public TestConfiguration(Set<Long> monitoredFlows) {
        compiler = new ConfigurationCompiler(Clock.systemUTC(), monitoredFlows);
    }

    TestConfiguration(Clock clock) {
        compiler = new ConfigurationCompiler(clock, Set.of());
    }

    public void publish(SampleFlow... flows) {
        publish(null, flows);
    }

    public void publish(String audienceId, SampleFlow... flows) {
        try {
            use(settings(audienceId, Duration.ZERO, flows), flows);
        } catch (JsonException exception) {
            throw new IllegalArgumentException(exception);
        }
        if (!current.unusableVersions().isEmpty()) {
            throw new IllegalArgumentException(current.unusableVersions().toString());
        }
    }

    /** The same, but some versions cannot be used. */
    public void publishWithProblems(SampleFlow... flows) {
        try {
            use(settings(null, Duration.ZERO, flows), flows);
        } catch (JsonException exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    /** The settings name these versions, but the server did not deliver those that are new. */
    public void publishWithoutVersions(SampleFlow... flows) {
        try {
            use(settings(null, Duration.ZERO, flows));
        } catch (JsonException exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    Configuration use(DeliveredSettings settings, SampleFlow... flows) throws JsonException {
        for (SampleFlow flow : flows) {
            versions.add(json(flow.version()));
        }
        last = new SettingsReader(last, versions::has).read(settings);
        current = compiler.compile(last, versions, current);
        return current;
    }

    static DeliveredSettings settings(String audienceId, Duration clockDifference, SampleFlow... flows)
            throws JsonException {
        List<JsonObject> settings = new ArrayList<>();
        for (String setting : SampleFlow.settings(List.of(flows))) {
            settings.add(json(setting));
        }
        JsonObject environment = json("{\"id\": 1, \"name\": \"Development\", \"type\": \"DEVELOPMENT\"}");
        return new DeliveredSettings("snapshot", environment, audienceId, settings, clockDifference);
    }

    static JsonObject json(String text) throws JsonException {
        return JsonObject.read(text.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public Optional<Configuration> current() {
        return Optional.of(current);
    }

    @Override
    public boolean knowsAllVersions(Instant now) {
        return isUpToDate;
    }

    @Override
    public void refreshSoon() {
        askedForRefresh.incrementAndGet();
    }
}
