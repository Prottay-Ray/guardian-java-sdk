package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** A configuration in memory, as other packages use it in their tests. */
public final class TestConfiguration implements ConfigurationSource {

    public final AtomicInteger askedForRefresh = new AtomicInteger();
    private final ConfigurationCompiler compiler =
            new ConfigurationCompiler(FakeGuardianServer.SERVICE_NAME, Clock.systemUTC());
    private Configuration current;

    public TestConfiguration(SampleFlow... flows) {
        publish(flows);
    }

    public void publish(SampleFlow... flows) {
        publish(null, flows);
    }

    public void publish(String audienceId, SampleFlow... flows) {
        try {
            List<JsonObject> versions = new ArrayList<>();
            for (SampleFlow flow : flows) {
                versions.add(JsonObject.read(flow.json().getBytes(StandardCharsets.UTF_8)));
            }
            JsonObject environment = JsonObject.read("{\"id\": 1, \"name\": \"Development\", \"type\": \"DEVELOPMENT\"}"
                    .getBytes(StandardCharsets.UTF_8));
            current = compiler.compile(
                    new ConfigurationDocument("1", environment, audienceId, versions, Duration.ZERO), current);
            if (!current.unusableVersions().isEmpty()) {
                throw new IllegalArgumentException(current.unusableVersions().toString());
            }
        } catch (JsonException exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    @Override
    public Optional<Configuration> current() {
        return Optional.of(current);
    }

    @Override
    public void refreshSoon() {
        askedForRefresh.incrementAndGet();
    }
}
