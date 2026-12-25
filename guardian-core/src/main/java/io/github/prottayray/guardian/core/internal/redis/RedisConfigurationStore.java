package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.configuration.SavedConfiguration;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Saves the configuration in Redis. All instances of a service share one copy, so only the first of them writes a new
 * one.
 */
final class RedisConfigurationStore implements ConfigurationStore {

    /** Arguments: the ID of the configuration. Answers whether it is there already. */
    static final Script IS_SAVED = Script.of("""
            return {redis.call('HGET', KEYS[1], 'id') == ARGV[1] and 'YES' or 'NO'}
            """);

    /** Arguments: the ID of the configuration, the configuration. */
    static final Script SAVE = Script.of("""
            redis.call('HSET', KEYS[1], 'id', ARGV[1], 'configuration', ARGV[2])
            return {'OK'}
            """);

    static final Script LOAD = Script.of("""
            return {redis.call('HGET', KEYS[1], 'configuration') or ''}
            """);

    // No request waits for it, and a configuration is much larger than a run.
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final ScriptRunner runner;
    private final ConfigurationFormat format;
    private final List<String> keys;

    RedisConfigurationStore(ScriptRunner runner, ConfigurationFormat format, String name) {
        this.runner = runner.withTimeout(TIMEOUT);
        this.format = format;
        this.keys = List.of("guardian:configuration:" + name);
    }

    @Override
    public void save(SavedConfiguration configuration) throws IOException {
        // Another key also needs another copy, because the old key will be removed one day.
        String id = configuration.settings().snapshotId() + " " + format.id();
        // Without the check, all instances would send the whole configuration after every change.
        if (!"YES".equals(run(IS_SAVED, List.of(id)))) {
            run(SAVE, List.of(id, format.write(configuration)));
        }
    }

    @Override
    public Optional<SavedConfiguration> load() throws IOException {
        String text = run(LOAD, List.of());
        return text.isEmpty() ? Optional.empty() : Optional.of(format.read(text));
    }

    private String run(Script script, List<String> arguments) throws IOException {
        try {
            return runner.run(script, keys, arguments).get(0);
        } catch (RedisException exception) {
            throw new IOException("Redis " + exception.getMessage(), exception);
        }
    }

    @Override
    public String toString() {
        return "the Redis of Guardian";
    }
}
