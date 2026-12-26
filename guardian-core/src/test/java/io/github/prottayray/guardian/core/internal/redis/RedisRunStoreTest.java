package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.RunStoreContract;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Collectors;

/** The real scripts in memory, so that tests can decide about the time. */
class RedisRunStoreTest extends RunStoreContract {

    @Override
    protected Surroundings newSurroundings() {
        return new RedisInMemory(new World());
    }

    private record RedisInMemory(World world) implements Surroundings {

        @Override
        public RunStore newInstance(KeyScope scope) {
            return world.newStores().forScope(scope);
        }

        @Override
        public Instant now() {
            return Instant.ofEpochMilli(world.milliseconds());
        }

        @Override
        public void waitFor(Duration duration) {
            world.waitFor(duration);
        }

        @Override
        public void hangFor(Duration duration) {
            world.hangFor(duration);
        }

        @Override
        public void setDown(boolean isDown) {
            world.redis.isDown = isDown;
        }

        @Override
        public void loseNextAnswer() {
            world.redis.lostAnswers = 1;
        }

        @Override
        public void loseData() {
            world.redis.entries.clear();
        }

        @Override
        public String content() {
            return world.redis.entries.entrySet().stream()
                    .filter(entry -> entry.getValue().expiresAt() > world.milliseconds())
                    .map(entry -> entry.getKey() + " " + entry.getValue().fields())
                    .collect(Collectors.joining("\n"));
        }
    }
}
