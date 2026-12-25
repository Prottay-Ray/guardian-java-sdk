package io.github.prottayray.guardian.spring;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A request that a flow refused.
 *
 * <p>Never pass the reason on to the client. It can tell somebody who guesses the values of a lookup that one of them
 * exists.
 *
 * @param stageName null when it is not certain which stage the request is
 * @param blocked whether the request was blocked. False in the mode {@code MONITOR}, where it only would have been
 */
public record FlowRefusal(
        long flowId,
        String flowName,
        @Nullable String stageName,
        RefusalReason reason,
        boolean blocked,
        Instant time) {}
