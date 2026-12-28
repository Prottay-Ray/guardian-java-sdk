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
    private final RedisConfigurationStore store = store(keyRing, "42");

    @Test
    void whenConfigurationIsSaved_thenItIsLoadedCompletely() throws IOException, JsonException {
        assertThat(store.load()).isEmpty();

        store.save(configuration("a", NOW));

        assertThat(store.load()).contains(configuration("a", NOW));
    }

    @Test
    void whenAnotherInstanceSavedItAlready_thenItIsNotSentAgain() throws IOException, JsonException {
        store.save(configuration("a", NOW));

        store(keyRing, "42").save(configuration("a", NOW.plusSeconds(1)));
        assertThat(store.load()).contains(configuration("a", NOW));

        store.save(configuration("b", NOW.plusSeconds(2)));
        assertThat(store.load()).contains(configuration("b", NOW.plusSeconds(2)));
    }

    @Test
    void whenCopyHasAnotherKey_thenItIsRefusedAndReplaced() throws IOException, JsonException {
        store(TestKeys.ring("k0"), "42").save(configuration("a", NOW));
        assertThatIOException().isThrownBy(store::load).withMessageContaining("the key \"k0\"");

        store.save(configuration("a", NOW));

        assertThat(store.load()).contains(configuration("a", NOW));
    }

    // In the format before contextKeys, which has the list of values to keep under another name.
    @Test
    void whenCopyHasOldFormat_thenItIsRefusedAndReplaced() throws IOException, JsonException, RedisException {
        String oldFormat = "guardian-configuration-3";
        String copy = new ConfigurationFormat(keyRing, "booking-service", null, "42")
                .write(configuration("a", NOW))
                .replaceFirst("guardian-configuration-\\d+", oldFormat);
        redis.run(
                RedisConfigurationStore.SAVE,
                List.of("guardian:configuration:booking-service/"),
                List.of("1", "a " + oldFormat + " k1", "42", copy));

        for (RedisConfigurationStore reader : List.of(store, store(keyRing, "43"))) {
            assertThatIOException()
                    .isThrownBy(reader::load)
                    .withMessageContaining("not written by this version of Guardian");
        }

        store.save(configuration("a", NOW));
        assertThat(store.load()).contains(configuration("a", NOW));
    }

    @Test
    void whenCredentialWasReplaced_thenCopyIsStillFoundUntilItsOwnIsKnown() throws IOException, JsonException {
        store.save(configuration("a", NOW));
        RedisConfigurationStore replaced = store(keyRing, "43");

        assertThat(replaced.load())
                .contains(new SavedConfiguration(configuration("a", NOW).settings(), List.of("version"), NOW, false));

        replaced.save(configuration("a", NOW.plusSeconds(1)));
        assertThat(replaced.load()).as("its environment is certain").contains(configuration("a", NOW.plusSeconds(1)));
    }

    @Test
    void whenEnvironmentsShareRedisAndKey_thenEachCredentialGetsItsOwnAndNewOneGetsNone()
            throws IOException, JsonException {
        store.save(configuration(1, "a", NOW));
        store(keyRing, "50").save(configuration(2, "b", NOW));

        assertThat(store.load()).contains(configuration(1, "a", NOW));
        assertThat(store(keyRing, "50").load()).contains(configuration(2, "b", NOW));
        assertThatIOException()
                .isThrownBy(store(keyRing, "43")::load)
                .withMessageContainingAll("several environments", "\"Shop 1\" (ID 1)", "\"Shop 2\" (ID 2)");
    }

    @Test
    void whenEnvironmentsShareOnlyRedis_thenNewCredentialGetsFlowsWithItsKey() throws IOException, JsonException {
        store.save(configuration(1, "a", NOW));
        store(TestKeys.ring("production"), "50").save(configuration(2, "b", NOW));

        assertThat(store(keyRing, "43").load())
                .map(SavedConfiguration::environmentName)
                .contains("\"Shop 1\" (ID 1)");
    }

    @Test
    void whenServiceOrAudienceIsAnother_thenNothingIsFound() throws IOException, JsonException {
        store.save(configuration("a", NOW));

        assertThat(new RedisConfigurationStore(redis, new ConfigurationFormat(keyRing, "payment-service", null, "42"))
                        .load())
                .isEmpty();
        assertThat(new RedisConfigurationStore(
                                redis, new ConfigurationFormat(keyRing, "booking-service", "team-a", "42"))
                        .load())
                .isEmpty();
    }

    @Test
    void whenRedisIsDown_thenMessageSaysSo() {
        redis.isDown = true;

        assertThatIOException().isThrownBy(store::load).withMessageStartingWith("Redis ");
    }

    private RedisConfigurationStore store(KeyRing keys, String credentialId) {
        return new RedisConfigurationStore(redis, new ConfigurationFormat(keys, "booking-service", null, credentialId));
    }

    private static SavedConfiguration configuration(String snapshotId, Instant savedAt) throws JsonException {
        return configuration(1, snapshotId, savedAt);
    }

    private static SavedConfiguration configuration(int environmentId, String snapshotId, Instant savedAt)
            throws JsonException {
        String json = "{\"id\": %d, \"name\": \"Shop %d\"}".formatted(environmentId, environmentId);
        JsonObject environment = JsonObject.read(json.getBytes(StandardCharsets.UTF_8));
        return new SavedConfiguration(
                new DeliveredSettings(snapshotId, environment, null, List.of(), Duration.ZERO),
                List.of("version"),
                savedAt,
                true);
    }
}
