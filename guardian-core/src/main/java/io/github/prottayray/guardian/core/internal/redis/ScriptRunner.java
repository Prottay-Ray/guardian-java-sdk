package io.github.prottayray.guardian.core.internal.redis;

import java.time.Duration;
import java.util.List;

public interface ScriptRunner extends AutoCloseable {

    // Waits a short time for the answer.
    List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException;

    // Does not wait, and ignores every problem.
    void send(Script script, List<String> keys, List<String> arguments);

    // The same connection with another time to wait. Nobody has to close it.
    ScriptRunner withTimeout(Duration timeout);

    // Never waits.
    boolean isConnected();

    @Override
    void close();
}
