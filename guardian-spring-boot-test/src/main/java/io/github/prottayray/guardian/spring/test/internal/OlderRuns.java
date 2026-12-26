package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.seal.RunSeal;
import io.github.prottayray.guardian.core.internal.seal.UnreadableRunException;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Makes single runs older. A clock that a test moves would do this to the runs of all other tests at the same time.
 *
 * @param cookieKeys the keys of the application
 * @param redisKeys the keys for the content of Redis
 */
record OlderRuns(RedisAge redis, KeyRing cookieKeys, KeyRing redisKeys) {

    /** Returns the new value of the cookie. When the run is in Redis, it becomes older there. */
    String makeOlder(KeyScope scope, long flowId, String cookie, Duration duration) {
        RunSeal seal = new RunSeal(cookieKeys, KeyPurpose.COOKIE, scope);
        FoundRun found = open(seal, flowId, cookie);
        if (found.reference() == null) {
            // It can come back from Redis, where a marker stays.
            redis.makeOlder(found.run().id(), duration, content -> content);
            return seal.seal(flowId, older(found.run(), duration));
        }
        RunSeal sealInRedis = new RunSeal(redisKeys, KeyPurpose.RUN, scope);
        redis.makeOlder(
                found.reference().runId(),
                duration,
                content -> sealInRedis.seal(
                        flowId, older(open(sealInRedis, flowId, content).run(), duration)));
        return cookie;
    }

    private static FoundRun open(RunSeal seal, long flowId, String text) {
        try {
            return seal.open(flowId, text);
        } catch (UnreadableRunException exception) {
            throw new IllegalStateException(
                    "A run of this test cannot be read. It " + exception.getMessage(), exception);
        }
    }

    private static Run older(Run run, Duration duration) {
        return new Run(
                run.id(),
                run.flowVersionId(),
                run.stageKey(),
                run.stageCount(),
                run.visit(),
                run.deviated(),
                run.startedAt().minus(duration),
                run.lastTransitionAt().minus(duration),
                run.expiresAt().minus(duration),
                minus(run.clientStayEndsAt(), duration),
                run.owner(),
                run.context());
    }

    private static @Nullable Instant minus(@Nullable Instant time, Duration duration) {
        return time == null ? null : time.minus(duration);
    }
}
