package io.github.prottayray.guardian.core.internal.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.configuration.SavedConfiguration;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.TestKeys;
import io.github.prottayray.guardian.fixture.InMemoryRedis;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class RedisConfigurationStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");

    private final KeyRing keyRing = TestKeys.ring("k1");
    private final InMemoryRedis redis = new InMemoryRedis(System::currentTimeMillis);
    private final RedisConfigurationStore store = store(keyRing, "42:");

    @Test
    void whenConfigurationIsSaved_thenItIsLoadedCompletely() throws IOException, JsonException {
        assertThat(store.load()).isEmpty();

        store.save(configuration("a", NOW));

        assertThat(store.load()).contains(configuration("a", NOW));
        assertThat(store(keyRing, "43:").load()).isEmpty();
    }

    @Test
    void whenAnotherInstanceSavedItAlready_thenItIsNotSentAgain() throws IOException, JsonException {
        store.save(configuration("a", NOW));

        store(keyRing, "42:").save(configuration("a", NOW.plusSeconds(1)));
        assertThat(store.load()).contains(configuration("a", NOW));

        store.save(configuration("b", NOW.plusSeconds(2)));
        assertThat(store.load()).contains(configuration("b", NOW.plusSeconds(2)));
    }

    @Test
    void whenCopyHasAnotherKey_thenItIsRefusedAndReplaced() throws IOException, JsonException {
        store(TestKeys.ring("k0"), "42:").save(configuration("a", NOW));
        assertThatIOException().isThrownBy(store::load).withMessageContaining("the key \"k0\"");

        store.save(configuration("a", NOW));

        assertThat(store.load()).contains(configuration("a", NOW));
    }

    @Test
    void whenRedisIsDown_thenMessageSaysSo() {
        redis.isDown = true;

        assertThatIOException().isThrownBy(store::load).withMessageStartingWith("Redis ");
    }

    private RedisConfigurationStore store(KeyRing keys, String name) {
        return new RedisConfigurationStore(redis, new ConfigurationFormat(keys, "booking-service", null), name);
    }

    private static SavedConfiguration configuration(String snapshotId, Instant savedAt) throws JsonException {
        JsonObject environment = JsonObject.read("{\"id\": 1}".getBytes(StandardCharsets.UTF_8));
        return new SavedConfiguration(
                new DeliveredSettings(snapshotId, environment, null, List.of(), Duration.ZERO),
                List.of("version"),
                savedAt);
    }
}
