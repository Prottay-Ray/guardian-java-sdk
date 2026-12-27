package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.key.InvalidKeyException;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.MasterKey;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.spring.internal.redis.LettuceScripts;
import io.github.prottayray.guardian.spring.internal.redis.RedisSettings;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.sync.RedisCommands;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.function.UnaryOperator;

/** A Redis in a container, whose content a test can make older. */
final class RealRedis implements RedisAge, AutoCloseable {

    // The same as MemoryRedis does with its entries.
    private static final String MAKE_OLDER = """
            for _, key in ipairs(redis.call('KEYS', 'guardian:*')) do
              if string.sub(key, -#ARGV[1]) == ARGV[1] then
                local left = redis.call('PTTL', key) - ARGV[2]
                if left > 0 then redis.call('PEXPIRE', key, left) else redis.call('DEL', key) end
              elseif string.find(key, ':index:', 1, true) and redis.call('ZSCORE', key, ARGV[1]) then
                redis.call('ZINCRBY', key, -ARGV[2], ARGV[1])
              end
            end
            return 'OK'
            """;

    private static final int ATTEMPTS = 3;

    private final RedisServer server = RedisServer.start();
    private final RedisClient client;
    private final RedisCommands<String, String> commands;
    private final KeyRing keys = newKeys();

    RealRedis() {
        client = RedisClient.create(address());
        commands = connect();
    }

    private RedisCommands<String, String> connect() {
        for (int attempt = 1; ; attempt++) {
            try {
                return client.connect().sync();
            } catch (RedisConnectionException exception) {
                if (attempt == ATTEMPTS) {
                    throw exception;
                }
            }
        }
    }

    private RedisURI address() {
        return RedisURI.create(server.host(), server.port());
    }

    private static KeyRing newKeys() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        try {
            return new KeyRing(Map.of("k1", MasterKey.parse(Base64.getEncoder().encodeToString(key))), "k1");
        } catch (InvalidKeyException exception) {
            throw new IllegalStateException(exception);
        }
    }

    KeyRing keys() {
        return keys;
    }

    RedisStores stores() {
        Duration timeout = Duration.ofSeconds(5);
        return RedisServer.awaitConnection(RedisStores.in(
                LettuceScripts.connect(new RedisSettings(address(), null, timeout, timeout)), keys, new LimitedLog()));
    }

    /** How often a script ran since the last call. */
    long countScripts() {
        long count = server.commands().entrySet().stream()
                .filter(command -> command.getKey().startsWith("eval"))
                .mapToLong(Map.Entry::getValue)
                .sum();
        commands.configResetstat();
        return count;
    }

    void clear() {
        commands.flushall();
    }

    @Override
    public void makeOlder(String runId, Duration duration, UnaryOperator<String> content) {
        for (String key : commands.keys("guardian:*:run:" + runId)) {
            commands.hset(key, "run", content.apply(commands.hget(key, "run")));
        }
        commands.eval(MAKE_OLDER, ScriptOutputType.STATUS, new String[0], runId, Long.toString(duration.toMillis()));
    }

    @Override
    public void close() {
        client.shutdown();
        server.close();
    }
}
