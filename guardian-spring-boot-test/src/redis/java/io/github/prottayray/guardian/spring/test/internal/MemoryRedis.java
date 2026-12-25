package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.redis.Script;
import io.github.prottayray.guardian.core.internal.redis.ScriptRunner;
import java.time.Duration;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

/** Runs the real scripts in this Java process. Like Redis, it runs one after the other. */
public final class MemoryRedis implements ScriptRunner, RedisAge {

    private final Map<String, MemoryEntry> entries = new TreeMap<>();
    private final Lock lock = new ReentrantLock();
    private final InstantSource time;
    private final Globals globals = JsePlatform.standardGlobals();
    private final Map<Script, LuaValue> compiled = new HashMap<>();
    private final MemoryCommands commands;

    public MemoryRedis(InstantSource time) {
        this.time = time;
        this.commands = new MemoryCommands(entries, time);
        LuaTable redis = new LuaTable();
        redis.set("call", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs arguments) {
                return commands.run(arguments);
            }
        });
        globals.set("redis", redis);
        // This Lua does not know the format %.0f, which is the only one in the scripts.
        globals.get("string").set("format", new TwoArgFunction() {
            @Override
            public LuaValue call(LuaValue format, LuaValue number) {
                return valueOf(String.format(Locale.ROOT, format.tojstring(), number.todouble()));
            }
        });
    }

    /** Everything that did not expire. Changing it changes what is stored. */
    public Map<String, MemoryEntry> entries() {
        return entries;
    }

    @Override
    public List<String> run(Script script, List<String> keys, List<String> arguments) {
        lock.lock();
        try {
            long now = time.millis();
            entries.values().removeIf(entry -> entry.expiresAt() <= now);
            globals.set("KEYS", MemoryCommands.toTable(keys));
            globals.set("ARGV", MemoryCommands.toTable(arguments));
            LuaValue answer = compiled.computeIfAbsent(script, unknown -> globals.load(unknown.source()))
                    .call();
            return IntStream.rangeClosed(1, answer.length())
                    .mapToObj(index -> answer.get(index).tojstring())
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void send(Script script, List<String> keys, List<String> arguments) {
        run(script, keys, arguments);
    }

    @Override
    public void makeOlder(String runId, Duration duration, UnaryOperator<String> content) {
        lock.lock();
        try {
            long milliseconds = duration.toMillis();
            entries.forEach((key, entry) -> {
                if (key.endsWith(":" + runId)) {
                    entry.expireAt(entry.expiresAt() - milliseconds);
                    entry.fields().computeIfPresent("run", (field, run) -> content.apply(run));
                } else if (key.contains(":index:")) {
                    entry.fields()
                            .computeIfPresent(
                                    runId, (member, score) -> Long.toString(Long.parseLong(score) - milliseconds));
                }
            });
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public ScriptRunner withTimeout(Duration timeout) {
        return this;
    }

    @Override
    public void close() {
        lock.lock();
        try {
            entries.clear();
        } finally {
            lock.unlock();
        }
    }
}
