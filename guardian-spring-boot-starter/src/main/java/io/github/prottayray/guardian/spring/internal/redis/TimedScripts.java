package io.github.prottayray.guardian.spring.internal.redis;

import io.github.prottayray.guardian.core.internal.redis.RedisException;
import io.github.prottayray.guardian.core.internal.redis.Script;
import io.github.prottayray.guardian.core.internal.redis.ScriptRunner;
import io.github.prottayray.guardian.spring.internal.TimeListener;
import java.time.Duration;
import java.util.List;

public final class TimedScripts implements ScriptRunner {

    private final ScriptRunner runner;
    private final TimeListener listener;

    public TimedScripts(ScriptRunner runner, TimeListener listener) {
        this.runner = runner;
        this.listener = listener;
    }

    @Override
    public List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException {
        long begin = System.nanoTime();
        boolean succeeded = false;
        try {
            List<String> answer = runner.run(script, keys, arguments);
            succeeded = true;
            return answer;
        } finally {
            listener.askedRedis(succeeded, System.nanoTime() - begin);
        }
    }

    @Override
    public void send(Script script, List<String> keys, List<String> arguments) {
        runner.send(script, keys, arguments);
    }

    // Not measured, because only saving the configuration uses it, and no request waits for that.
    @Override
    public ScriptRunner withTimeout(Duration timeout) {
        return runner.withTimeout(timeout);
    }

    @Override
    public boolean isConnected() {
        return runner.isConnected();
    }

    @Override
    public void close() {
        runner.close();
    }
}
