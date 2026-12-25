package io.github.prottayray.guardian.core.internal.redis;

import java.time.Duration;
import java.util.List;

/** Sends scripts to Redis. The starter implements it with a Redis client. */
public interface ScriptRunner extends AutoCloseable {

    /**
     * Waits a short time for the answer.
     *
     * @throws RedisException when there is no connection, no answer in time, or an error
     */
    List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException;

    /** Does not wait, and ignores every problem. */
    void send(Script script, List<String> keys, List<String> arguments);

    /** The same connection with another time to wait for an answer. Nobody has to close it. */
    ScriptRunner withTimeout(Duration timeout);

    /** Whether there is a connection now. Never waits. */
    boolean isConnected();

    @Override
    void close();
}
