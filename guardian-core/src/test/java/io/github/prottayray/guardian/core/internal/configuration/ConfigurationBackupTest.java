package io.github.prottayray.guardian.core.internal.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.prottayray.guardian.core.internal.client.DeliveredSettings;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.saved.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.saved.SavedConfiguration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

class ConfigurationBackupTest {

    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");
    private static final Instant BEFORE = NOW.minusSeconds(60);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ConfigurationBackup.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Place file = new Place("the file");
    private final Place redis = new Place("Redis");
    private final ConfigurationBackup backup =
            new ConfigurationBackup(List.of(file, redis), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void listenToLog() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void restoreLog() {
        logger.detachAppender(logs);
    }

    @Test
    void whenBothPlacesHaveFlows_thenNewestIsFirst() throws JsonException {
        file.saved = configuration(1, BEFORE, true);
        redis.saved = configuration(1, NOW, true);
        assertThat(places()).containsExactly("Redis", "the file");

        file.saved = configuration(1, NOW, true);
        assertThat(places()).as("at the same time").containsExactly("the file", "Redis");
    }

    @Test
    void whenOnePlaceIsEmptyOrBroken_thenOtherOneIsUsed() throws JsonException {
        redis.saved = configuration(1, NOW, true);
        assertThat(places()).containsExactly("Redis");

        file.isBroken = true;
        assertThat(places()).containsExactly("Redis");
        assertThat(places()).containsExactly("Redis");
        assertThat(messages(Level.WARN)).containsExactly("The saved configuration in the file cannot be used. broken");
    }

    @Test
    void whenNewestFlowsCannotBeUsed_thenOlderOnesAre() throws JsonException {
        file.saved = configuration(1, BEFORE, true);
        redis.saved =
                new SavedConfiguration(configuration(1, NOW, true).settings(), List.of("not a version"), NOW, true);

        Optional<UsedBackup> used = new SavedFlows(backup, new LoadedVersions("booking-service")).use(settings -> {});

        assertThat(used).map(UsedBackup::place).contains("the file");
        assertThat(messages(Level.WARN)).singleElement().asString().contains("in Redis cannot be used");
    }

    @Test
    void whenOnlyOneCopyIsFromThisCredential_thenOtherEnvironmentsAreIgnored() throws JsonException {
        file.saved = configuration(2, NOW, false);
        redis.saved = configuration(1, BEFORE, true);

        assertThat(places()).containsExactly("Redis");
        assertThat(messages(Level.ERROR)).isEmpty();
    }

    @Test
    void whenNobodyKnowsTheRightEnvironment_thenNoneIsUsedAndLogNamesThem() throws JsonException {
        file.saved = configuration(2, NOW, false);
        redis.saved = configuration(1, BEFORE, false);

        assertThat(places()).isEmpty();
        assertThat(places()).isEmpty();

        assertThat(messages(Level.ERROR))
                .singleElement()
                .asString()
                .contains("\"Environment 2\" (ID 2) in the file, \"Environment 1\" (ID 1) in Redis", "uses none");
    }

    @Test
    void whenOnePlaceCannotBeWritten_thenOtherOneIsAndFirstIsTriedAgain() throws JsonException {
        FlowSettings settings = new SettingsReader(null, id -> true)
                .read(configuration(1, NOW, true).settings());
        file.isBroken = true;

        backup.save(settings, new LoadedVersions("booking-service"));
        backup.save(settings, new LoadedVersions("booking-service"));

        assertThat(file.saves).isZero();
        assertThat(redis.saves).isEqualTo(1);
        assertThat(messages(Level.WARN))
                .singleElement()
                .asString()
                .contains("cannot be saved in the file, so only the copy in the other place");

        file.isBroken = false;
        backup.save(settings, new LoadedVersions("booking-service"));
        backup.save(settings, new LoadedVersions("booking-service"));

        assertThat(file.saves).isEqualTo(1);
        assertThat(redis.saves).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenOnePlaceHasDefect_thenOtherOneIsStillUsed(Runnable defect) throws JsonException {
        redis.saved = configuration(1, NOW, true);
        file.defect = defect;
        FlowSettings settings = new SettingsReader(null, id -> true).read(redis.saved.settings());

        backup.save(settings, new LoadedVersions("booking-service"));

        assertThat(redis.saves).isEqualTo(1);
        assertThat(places()).containsExactly("Redis");
        assertThat(messages(Level.WARN)).hasSize(2);
    }

    @ParameterizedTest
    @MethodSource("io.github.prottayray.guardian.fixture.DefectKinds#all")
    void whenUsingNewestFlowsHasDefect_thenOlderOnesAreUsed(Runnable defect) throws JsonException {
        file.saved = configuration(1, BEFORE, true);
        redis.saved = configuration(1, NOW, true);
        AtomicInteger uses = new AtomicInteger();

        Optional<UsedBackup> used = new SavedFlows(backup, new LoadedVersions("booking-service")).use(settings -> {
            if (uses.incrementAndGet() == 1) {
                defect.run();
            }
        });

        assertThat(used).map(UsedBackup::place).contains("the file");
    }

    private List<String> places() {
        return backup.load().stream().map(ConfigurationBackup.Copy::place).toList();
    }

    private List<String> messages(Level level) {
        return logs.list.stream()
                .filter(event -> event.getLevel() == level)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private static SavedConfiguration configuration(int environment, Instant savedAt, boolean isOfThisCredential)
            throws JsonException {
        String json =
                "{\"id\": %d, \"name\": \"Environment %d\", \"type\": \"STAGING\"}".formatted(environment, environment);
        return new SavedConfiguration(
                new DeliveredSettings(
                        "a", JsonObject.read(json.getBytes(StandardCharsets.UTF_8)), null, List.of(), Duration.ZERO),
                List.of(),
                savedAt,
                isOfThisCredential);
    }

    private static final class Place implements ConfigurationStore {

        private final String name;
        private SavedConfiguration saved;
        private boolean isBroken;
        private int saves;
        private Runnable defect = () -> {};

        private Place(String name) {
            this.name = name;
        }

        @Override
        public void save(SavedConfiguration configuration) throws IOException {
            failIfBroken();
            saves++;
        }

        @Override
        public Optional<SavedConfiguration> load() throws IOException {
            failIfBroken();
            return Optional.ofNullable(saved);
        }

        private void failIfBroken() throws IOException {
            defect.run();
            if (isBroken) {
                throw new IOException("broken");
            }
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
