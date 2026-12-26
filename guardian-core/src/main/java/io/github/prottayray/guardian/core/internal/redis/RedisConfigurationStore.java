package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.configuration.SavedConfiguration;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Saves the configuration in Redis. All instances of a service share one copy for each environment, so only the first of
 * them writes a new one.
 *
 * <p>One hash belongs to a service and an audience. It has the copies of all environments that share this Redis, and the
 * environment of each credential. So a new credential also finds the copy. Decision 3 has the rules.
 */
final class RedisConfigurationStore implements ConfigurationStore {

    /** Arguments: the environment, the ID of the configuration, the credential. Answers whether all of it is there. */
    static final Script IS_SAVED = Script.of("""
            return {redis.call('HGET', KEYS[1], 'id:' .. ARGV[1]) == ARGV[2]
              and redis.call('HGET', KEYS[1], 'credential:' .. ARGV[3]) == ARGV[1] and 'YES' or 'NO'}
            """);

    /** Arguments: the environment, the ID of the configuration, the credential, the configuration. */
    static final Script SAVE = Script.of("""
            redis.call('HSET', KEYS[1], 'id:' .. ARGV[1], ARGV[2], 'configuration:' .. ARGV[1], ARGV[4],
              'credential:' .. ARGV[3], ARGV[1])
            return {'OK'}
            """);

    /**
     * Arguments: the credential. Answers {@code KNOWN} and the configuration of its environment, or {@code UNKNOWN} and
     * those of all environments.
     */
    static final Script LOAD = Script.of("""
            local environment = redis.call('HGET', KEYS[1], 'credential:' .. ARGV[1])
            if environment then
              return {'KNOWN', redis.call('HGET', KEYS[1], 'configuration:' .. environment) or ''}
            end
            local found = {'UNKNOWN'}
            local all = redis.call('HGETALL', KEYS[1])
            for i = 1, #all, 2 do
              if string.sub(all[i], 1, 14) == 'configuration:' then found[#found + 1] = all[i + 1] end
            end
            return found
            """);

    // No request waits for it, and a configuration is much larger than a run.
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final ScriptRunner runner;
    private final ConfigurationFormat format;
    private final List<String> keys;

    RedisConfigurationStore(ScriptRunner runner, ConfigurationFormat format) {
        this.runner = runner.withTimeout(TIMEOUT);
        this.format = format;
        this.keys = List.of("guardian:configuration:" + format.owner());
    }

    @Override
    public void save(SavedConfiguration configuration) throws IOException {
        String environment = configuration.environmentId().toString();
        // Another key also needs another copy, because the old key will be removed one day.
        String id = configuration.settings().snapshotId() + " " + format.id();
        // Without the check, all instances would send the whole configuration after every change.
        List<String> answer = run(IS_SAVED, List.of(environment, id, format.credentialId()));
        if (!"YES".equals(answer.get(0))) {
            run(SAVE, List.of(environment, id, format.credentialId(), format.write(configuration)));
        }
    }

    @Override
    public Optional<SavedConfiguration> load() throws IOException {
        List<String> answer = run(LOAD, List.of(format.credentialId()));
        List<String> copies = answer.subList(1, answer.size()).stream()
                .filter(copy -> !copy.isEmpty())
                .toList();
        if (copies.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(
                "KNOWN".equals(answer.get(0)) ? format.read(copies.get(0)).ofThisCredential() : readOnly(copies));
    }

    /** Reads the only copy that has a key of this application. */
    private SavedConfiguration readOnly(List<String> copies) throws IOException {
        List<SavedConfiguration> readable = new ArrayList<>();
        IOException problem = new IOException("There is none");
        for (String copy : copies) {
            try {
                readable.add(format.read(copy));
            } catch (IOException exception) {
                // Mostly it belongs to an environment with other keys.
                problem = exception;
            }
        }
        if (readable.isEmpty()) {
            throw problem;
        }
        if (readable.size() > 1) {
            throw new IOException("It has the flows of several environments: "
                    + readable.stream().map(SavedConfiguration::environmentName).collect(Collectors.joining(", "))
                    + ". None of them was saved with the credential of this application, so Guardian cannot know which one"
                    + " is right. Use different keys in each environment, then only the right one can be read");
        }
        return readable.get(0);
    }

    private List<String> run(Script script, List<String> arguments) throws IOException {
        try {
            return runner.run(script, keys, arguments);
        } catch (RedisException exception) {
            throw new IOException("Redis " + exception.getMessage(), exception);
        }
    }

    @Override
    public String toString() {
        return "the Redis of Guardian";
    }
}
