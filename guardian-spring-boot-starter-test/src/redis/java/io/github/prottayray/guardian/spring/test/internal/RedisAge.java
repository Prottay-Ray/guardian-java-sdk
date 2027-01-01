package io.github.prottayray.guardian.spring.test.internal;

import java.time.Duration;
import java.util.function.UnaryOperator;

@FunctionalInterface
interface RedisAge {

    // content does the same with the encrypted run.
    void makeOlder(String runId, Duration duration, UnaryOperator<String> content);
}
