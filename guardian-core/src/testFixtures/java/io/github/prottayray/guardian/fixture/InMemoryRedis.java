package io.github.prottayray.guardian.fixture;

import io.github.prottayray.guardian.core.internal.redis.RedisException;
import io.github.prottayray.guardian.core.internal.redis.Script;
import io.github.prottayray.guardian.core.internal.redis.ScriptRunner;
import io.github.prottayray.guardian.spring.test.internal.MemoryEntry;
import io.github.prottayray.guardian.spring.test.internal.MemoryRedis;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

// The Redis of the module for tests, with failures and a clock that a test controls.
public final class InMemoryRedis implements ScriptRunner {

    public final Map<String, MemoryEntry> entries;
    // Without the renewals.
    public int calls;
    // How many of the next answers get lost although Redis does what it should.
    public int lostAnswers;
    // How many of the next answers get lost in a defect of Guardian.
    public int defects;

    // Also when the answer got lost.
    public int saves;

    public boolean isDown;
    public boolean isConnected = true;
    // Changes a script, to show that a test notices it.
    public UnaryOperator<String> change = UnaryOperator.identity();

    private final MemoryRedis redis;

    public InMemoryRedis(LongSupplier milliseconds) {
        redis = new MemoryRedis(() -> Instant.ofEpochMilli(milliseconds.getAsLong()));
        entries = redis.entries();
    }

    @Override
    public List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException {
        calls++;
        if (isDown) {
            throw new RedisException("is down in this test");
        }
        List<String> answer = execute(script, keys, arguments);
        if (defects > 0) {
            defects--;
            throw new NoSuchMethodError("This is a defect");
        }
        if (lostAnswers > 0) {
            lostAnswers--;
            throw new RedisException("did not answer in this test");
        }
        return answer;
    }

    @Override
    public void send(Script script, List<String> keys, List<String> arguments) {
        if (!isDown) {
            execute(script, keys, arguments);
        }
    }

    private List<String> execute(Script script, List<String> keys, List<String> arguments) {
        boolean wasSaved = isSaved(keys);
        List<String> answer = redis.run(new Script(change.apply(script.source()), script.sha()), keys, arguments);
        if (!wasSaved && isSaved(keys)) {
            saves++;
        }
        return answer;
    }

    private boolean isSaved(List<String> keys) {
        MemoryEntry lock = entries.get(keys.get(0));
        return lock != null && lock.fields().getOrDefault("", "").startsWith("+");
    }

    @Override
    public boolean isConnected() {
        return isConnected;
    }

    @Override
    public ScriptRunner withTimeout(Duration timeout) {
        return this;
    }

    @Override
    public void close() {
        redis.close();
    }
}
