package io.github.prottayray.guardian.spring;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A request that a flow refused. Only Guardian implements it, and a later version can add methods.
 *
 * <p>Never pass the reason on to the client. It can tell somebody who guesses the values of a lookup that one of them
 * exists.
 */
public interface FlowRefusal {

    long flowId();

    /** The name of the flow in the console. It can change, and two flows can have the same one. */
    String flowName();

    /** Null when it is not certain which stage the request is. */
    @Nullable String stageName();

    RefusalReason reason();

    /** Whether the request was blocked. False in the mode {@code MONITOR}, where it only would have been. */
    boolean blocked();

    Instant time();
}
