package io.github.prottayray.guardian.spring.test.internal;

import java.time.Duration;
import java.util.function.UnaryOperator;

/** Makes what Redis has about a run older. */
@FunctionalInterface
interface RedisAge {

    /**
     * Lets time pass for one run.
     *
     * @param content does the same with the encrypted run
     */
    void makeOlder(String runId, Duration duration, UnaryOperator<String> content);
}
