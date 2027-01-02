package io.github.prottayray.guardian.spring.internal.redis;

import io.github.prottayray.guardian.core.internal.redis.RedisException;
import io.github.prottayray.guardian.core.internal.redis.Script;
import io.github.prottayray.guardian.core.internal.redis.ScriptRunner;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisNoScriptException;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.async.RedisAsyncCommands;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/*
 * All requests share one connection. The exceptions of Lettuce can contain the command, and with it a run. So they are
 * not passed on as a cause.
 */
@SuppressWarnings("PMD.PreserveStackTrace")
public final class LettuceScripts implements ScriptRunner {

    private static final int TIMEOUTS_BEFORE_NEW_CONNECTION = 5;

    private final RedisConnector connector;
    private final Duration timeout;
    private final AtomicInteger timeouts = new AtomicInteger();

    private LettuceScripts(RedisConnector connector, Duration timeout) {
        this.connector = connector;
        this.timeout = timeout;
    }

    // Keeps trying in the background when this takes too long. Never fails.
    public static LettuceScripts connect(RedisSettings settings) {
        RedisConnector connector = new RedisConnector(settings);
        connector.connect();
        return new LettuceScripts(connector, settings.timeout());
    }

    @Override
    public List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException {
        RedisAsyncCommands<String, String> commands = connector.commands();
        CompletionStage<List<String>> answer = start(commands, script, keys, arguments);
        try {
            List<String> texts = answer.toCompletableFuture().get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            timeouts.set(0);
            return texts;
        } catch (TimeoutException exception) {
            answer.toCompletableFuture().cancel(true);
            replaceIfDead(commands);
            throw new RedisException("did not answer within " + timeout.toMillis() + " ms");
        } catch (InterruptedException exception) {
            // Otherwise a script that Redis does not know yet would be sent again, after the lock was released.
            answer.toCompletableFuture().cancel(true);
            Thread.currentThread().interrupt();
            throw new RedisException("was not asked to the end, because the request was interrupted");
        } catch (ExecutionException exception) {
            if (isReplica(exception.getCause())) {
                connector.replace(commands, "is only a replica now, and Guardian connects again");
            }
            throw new RedisException(describe(exception));
        }
    }

    // Nobody notices when a firewall or a failover drops a connection silently. The computer would wait for minutes.
    private void replaceIfDead(RedisAsyncCommands<String, String> commands) {
        if (timeouts.incrementAndGet() >= TIMEOUTS_BEFORE_NEW_CONNECTION) {
            timeouts.set(0);
            connector.replace(commands, "did not answer, and Guardian connects again");
        }
    }

    @Override
    public void send(Script script, List<String> keys, List<String> arguments) {
        try {
            // With the whole text. Otherwise Redis could ask for it, and a later command would come first.
            connector
                    .commands()
                    .eval(
                            script.source(),
                            ScriptOutputType.MULTI,
                            keys.toArray(String[]::new),
                            arguments.toArray(String[]::new));
        } catch (RedisException ignored) {
            // Whoever sends this does not need an answer.
        }
    }

    @Override
    public ScriptRunner withTimeout(Duration other) {
        return new LettuceScripts(connector, other);
    }

    @Override
    public boolean isConnected() {
        return connector.isConnected();
    }

    private static CompletionStage<List<String>> start(
            RedisAsyncCommands<String, String> commands, Script script, List<String> keys, List<String> arguments) {
        String[] names = keys.toArray(String[]::new);
        String[] values = arguments.toArray(String[]::new);
        return commands.<List<String>>evalsha(script.sha(), ScriptOutputType.MULTI, names, values)
                .exceptionallyCompose(problem -> isUnknownScript(problem)
                        ? commands.eval(script.source(), ScriptOutputType.MULTI, names, values)
                        : failed(problem));
    }

    private static CompletionStage<List<String>> failed(Throwable problem) {
        return CompletableFuture.failedFuture(problem);
    }

    /*
     * After a failover, the address can lead to another server, while this one still answers. The message of Redis 6
     * does not begin with the code.
     */
    private static boolean isReplica(@Nullable Throwable problem) {
        return problem instanceof RedisCommandExecutionException
                && problem.getMessage() != null
                && problem.getMessage().contains("READONLY ");
    }

    private static boolean isUnknownScript(Throwable problem) {
        return problem instanceof RedisNoScriptException || problem.getCause() instanceof RedisNoScriptException;
    }

    // Without the command, which contains the run.
    static String describe(Throwable problem) {
        Throwable cause = problem;
        while (cause.getCause() != null && !(cause instanceof RedisCommandExecutionException)) {
            cause = cause.getCause();
        }
        if (cause instanceof RedisCommandExecutionException && cause.getMessage() != null) {
            // Redis begins every error with a code, such as OOM, READONLY or NOPERM.
            return "answered with the error " + cause.getMessage().split("[ :]", 2)[0];
        }
        return "cannot be reached (" + cause.getClass().getSimpleName() + ")";
    }

    @Override
    public void close() {
        connector.close();
    }
}
