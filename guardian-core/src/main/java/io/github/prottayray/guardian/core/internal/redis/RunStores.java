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
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Creates the store for an environment and audience, which are only known when the configuration is loaded. */
public interface RunStores extends AutoCloseable {

    RunStore forScope(KeyScope scope);

    /**
     * Keeps the last configuration in the same Redis. Empty when there is none.
     *
     * @param name has to differ for applications that get different flows
     */
    Optional<ConfigurationStore> configurationStore(ConfigurationFormat format, String name);

    /** Whether Redis can be used now. Never waits. */
    RedisState state();

    @Override
    void close();

    /** Keeps runs in Redis. */
    static RunStores in(ScriptRunner runner, KeyRing keyRing, LimitedLog log) {
        PausingScripts scripts = new PausingScripts(runner, System::nanoTime);
        LockRenewal renewal = new LockRenewal(log).start();
        return new RunStores() {

            @Override
            public RunStore forScope(KeyScope scope) {
                return new RedisRunStore(scripts, renewal, keyRing, scope);
            }

            @Override
            public Optional<ConfigurationStore> configurationStore(ConfigurationFormat format, String name) {
                return Optional.of(new RedisConfigurationStore(runner, format, name));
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

    /** For an application without Redis. Stages that need it are not available. */
    static RunStores none() {
        return new NoRunStores();
    }

    /** Refuses every run. */
    final class NoRunStores implements RunStores, RunStore {

        private NoRunStores() {}

        @Override
        public RunStore forScope(KeyScope scope) {
            return this;
        }

        @Override
        public Optional<ConfigurationStore> configurationStore(ConfigurationFormat format, String name) {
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
        public List<RunReference> find(Map<Long, Set<ValueGroup>> wanted) throws RunLockException {
            throw notConfigured();
        }

        @Override
        public RunLock open(long flowId, RunReference reference, Permission permission) throws RunLockException {
            throw notConfigured();
        }

        private static RunLockException notConfigured() {
            return new RunLockException(
                    Verdict.UNAVAILABLE, "it needs Redis, and guardian.redis.url or guardian.redis.host is not set");
        }

        @Override
        public void close() {
            // There is nothing to close.
        }
    }
}
