package io.github.prottayray.guardian.core.internal.configuration;

import io.github.prottayray.guardian.core.internal.client.ConfigurationClient;
import io.github.prottayray.guardian.core.internal.client.ConfigurationDocument;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException;
import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Loads configurations and holds the current one. Only one thread may load, and all others can read. */
final class ConfigurationLoader {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationLoader.class);
    private static final Duration ACCEPTED_CLOCK_DIFFERENCE = Duration.ofSeconds(5);

    private final ConfigurationClient client;
    private final ConfigurationCompiler compiler;
    private final @Nullable ConfigurationStore store;
    private final boolean hasRedis;
    private final Clock clock;
    private volatile @Nullable Configuration current;
    // Only used by the thread that loads.
    private boolean savingFailed;
    private boolean clockDiffers;
    private List<String> withoutRedis = List.of();

    ConfigurationLoader(ConfigurationClient client, @Nullable ConfigurationStore store, boolean hasRedis, Clock clock) {
        this.client = client;
        this.compiler = new ConfigurationCompiler(client.serviceName(), clock);
        this.store = store;
        this.hasRedis = hasRedis;
        this.clock = clock;
    }

    Optional<Configuration> current() {
        return Optional.ofNullable(current);
    }

    /** Asks guardian-server for a new configuration. */
    void load() throws ConfigurationLoadException {
        Configuration known = current;
        Optional<ConfigurationDocument> document = client.load(known == null ? null : known.snapshotId());
        if (document.isPresent()) {
            use(document.get());
            save(document.get());
            warnAboutClock(document.get().clockDifference());
        }
    }

    /** Uses the saved configuration. Returns false when there is none that can be used. */
    boolean loadSaved() {
        if (store == null) {
            return false;
        }
        try {
            Optional<ConfigurationStore.Saved> saved = store.load();
            if (saved.isEmpty()) {
                return false;
            }
            use(saved.get().document());
            Duration age = Duration.between(saved.get().savedAt(), clock.instant());
            LOG.warn(
                    "Guardian uses the configuration that was saved in {} at {}, {} hours ago. Changes since then are"
                            + " missing until guardian-server answers",
                    store,
                    saved.get().savedAt(),
                    age.toHours());
            return true;
        } catch (IOException | ConfigurationLoadException exception) {
            LOG.warn("The saved configuration in {} cannot be used. {}", store, exception.getMessage());
            return false;
        }
    }

    private void use(ConfigurationDocument document) throws ConfigurationLoadException {
        try {
            Configuration loaded = compiler.compile(document, current);
            current = loaded;
            report(loaded);
            reportMissingRedis(loaded);
        } catch (JsonException exception) {
            throw new ConfigurationLoadException(
                    Reason.INVALID_ANSWER, "The configuration cannot be read: " + exception.getMessage(), exception);
        }
    }

    private void save(ConfigurationDocument document) {
        if (store == null) {
            return;
        }
        try {
            Instant now = clock.instant();
            store.save(document, now);
            savingFailed = false;
        } catch (IOException exception) {
            if (!savingFailed) {
                savingFailed = true;
                LOG.warn(
                        "The Guardian configuration cannot be saved in {}, so this application cannot start while"
                                + " guardian-server is down. Check that the directory exists and can be written",
                        store,
                        exception);
            }
        }
    }

    // The runs in cookies use the clock of this computer, and those of other instances have to agree.
    private void warnAboutClock(Duration difference) {
        boolean differs = difference.abs().compareTo(ACCEPTED_CLOCK_DIFFERENCE) > 0;
        if (differs && !clockDiffers) {
            LOG.warn(
                    "The clock of this computer is {} seconds {} the clock of guardian-server. Flows can expire too"
                            + " early or too late. Synchronise the clocks",
                    difference.abs().toSeconds(),
                    difference.isNegative() ? "behind" : "ahead of");
        }
        clockDiffers = differs;
    }

    private void reportMissingRedis(Configuration loaded) {
        List<String> affected = hasRedis
                ? List.of()
                : loaded.flows().stream()
                        .filter(Flow::enabled)
                        .flatMap(flow -> flow.stagesWithRedis().stream()
                                .map(stage ->
                                        "stage \"" + stage + "\" of flow \"" + flow.name() + "\" (" + flow.id() + ")"))
                        .toList();
        if (!affected.isEmpty() && !affected.equals(withoutRedis)) {
            LOG.error(
                    "Guardian cannot protect {}, because their runs are kept in Redis (storage SERVER) and this"
                            + " application has none for Guardian. Enforced flows answer them with 503. Set"
                            + " guardian.redis.url, or guardian.redis.host and the other properties below"
                            + " guardian.redis, to the Redis that all services of the flow share",
                    affected);
        }
        withoutRedis = affected;
    }

    private static void report(Configuration loaded) {
        LOG.info(
                "Loaded Guardian configuration {} for environment {} with {} flows",
                loaded.snapshotId(),
                loaded.environment().name(),
                loaded.flows().size());
        loaded.unusableVersions()
                .forEach(unusable -> LOG.error(
                        "Version {} of flow \"{}\" (flow {}) cannot be used. {}",
                        unusable.versionNumber(),
                        unusable.flowName(),
                        unusable.flowId(),
                        unusable.problem()));
    }
}
