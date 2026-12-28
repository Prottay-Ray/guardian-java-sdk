package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.expression.ValueGroup;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunLockException;
import io.github.prottayray.guardian.core.internal.run.RunReference;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.RunStores;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface RedisStores extends RunStores, AutoCloseable {

    // Empty without Redis.
    Optional<ConfigurationStore> configurationStore(ConfigurationFormat format);

    // Never waits.
    RedisState state();

    @Override
    void close();

    static RedisStores in(ScriptRunner runner, KeyRing keyRing, LimitedLog log) {
        PausingScripts scripts = new PausingScripts(runner, System::nanoTime);
        LockRenewal renewal = new LockRenewal(log).start();
        return new RedisStores() {

            @Override
            public RunStore forScope(KeyScope scope) {
                return new RedisRunStore(scripts, renewal, keyRing, scope);
            }

            @Override
            public Optional<ConfigurationStore> configurationStore(ConfigurationFormat format) {
                return Optional.of(new RedisConfigurationStore(runner, format));
            }

            @Override
            public RedisState state() {
                return scripts.state();
            }

            @Override
            public void close() {
                renewal.close();
                runner.close();
            }
        };
    }

    // Stages that need Redis are then not available.
    static RedisStores none() {
        return new NoRedisStores();
    }

    final class NoRedisStores implements RedisStores, RunStore {

        private NoRedisStores() {}

        @Override
        public RunStore forScope(KeyScope scope) {
            return this;
        }

        @Override
        public Optional<ConfigurationStore> configurationStore(ConfigurationFormat format) {
            return Optional.empty();
        }

        @Override
        public RedisState state() {
            return RedisState.NOT_CONFIGURED;
        }

        @Override
        public RunLock start(long flowId) throws RunLockException {
            throw notConfigured();
        }

        @Override
        public RunLock enter(long flowId, Run run) throws RunLockException {
            throw notConfigured();
        }

        @Override
        public List<RunReference> find(Map<UUID, Set<ValueGroup>> wanted) throws RunLockException {
            throw notConfigured();
        }

        @Override
        public RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException {
            throw notConfigured();
        }

        private static RunLockException notConfigured() {
            return new RunLockException(
                    Verdict.UNAVAILABLE,
                    "this service has no server-side storage. Set guardian.redis.url or guardian.redis.host");
        }

        @Override
        public void close() {}
    }
}
