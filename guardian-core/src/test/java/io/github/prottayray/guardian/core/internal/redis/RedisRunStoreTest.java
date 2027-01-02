package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.core.internal.redis.World.send;
import static io.github.prottayray.guardian.core.internal.redis.World.succeed;
import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.RunStoreContract;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

// The real scripts in memory, so that tests can decide about the time.
class RedisRunStoreTest extends RunStoreContract {

    @Override
    protected Surroundings newSurroundings() {
        return new RedisInMemory(new World());
    }

    // Both are encrypted with the same key, so somebody who can write to Redis could exchange them.
    @Test
    void whenRedisHasReferenceInsteadOfRun_thenRunIsNotFound() {
        World world = new World(flow(1).stage("book", "storagePolicy", "SERVER").stage("pay"));
        Map<String, String> cookies =
                succeed(send(world.newInstance(), Map.of(), "book").orElseThrow(), Map.of());
        String reference = cookies.values().iterator().next();
        world.redis.entries.values().forEach(entry -> entry.fields().replace("run", reference));

        assertThat(send(world.newInstance(), cookies, "pay").orElseThrow().blockedWith())
                .contains(Verdict.RUN_NOT_FOUND);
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
