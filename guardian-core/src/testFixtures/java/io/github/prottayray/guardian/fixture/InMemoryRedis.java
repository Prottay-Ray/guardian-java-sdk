package io.github.prottayray.guardian.fixture;

import io.github.prottayray.guardian.core.internal.redis.RedisException;
import io.github.prottayray.guardian.core.internal.redis.Script;
import io.github.prottayray.guardian.core.internal.redis.ScriptRunner;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JsePlatform;

/** Runs the real scripts in this Java process, with a clock that a test controls. */
public final class InMemoryRedis implements ScriptRunner {

    /** All keys that did not expire, in a form that a test can compare. */
    public final Map<String, Entry> entries = new TreeMap<>();
    /** The scripts that were run, without the renewals. */
    public int calls;
    /** How many of the next answers get lost although Redis does what it should. */
    public int lostAnswers;

    /** How often a run was saved, also when the answer got lost. */
    public int saves;

    public boolean isDown;
    /** Changes a script, to show that a test notices it. */
    public UnaryOperator<String> change = UnaryOperator.identity();

    private final LongSupplier milliseconds;
    private final Globals globals = JsePlatform.standardGlobals();
    private final Map<Script, LuaValue> compiled = new HashMap<>();
    private final Map<String, Command> commands = new HashMap<>();

    public InMemoryRedis(LongSupplier milliseconds) {
        this.milliseconds = milliseconds;
        addCommandsForReading();
        addCommandsForWriting();
        addCommandsForSortedSets();
        LuaTable redis = new LuaTable();
        redis.set("call", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs arguments) {
                return runCommand(arguments.arg1().tojstring(), arguments);
            }
        });
        globals.set("redis", redis);
        // This Lua does not know the format %.0f, which is the only one in the scripts.
        globals.get("string").set("format", new TwoArgFunction() {
            @Override
            public LuaValue call(LuaValue format, LuaValue number) {
                return LuaValue.valueOf(String.format(Locale.ROOT, format.tojstring(), number.todouble()));
            }
        });
    }

    @Override
    public List<String> run(Script script, List<String> keys, List<String> arguments) throws RedisException {
        calls++;
        if (isDown) {
            throw new RedisException("is down in this test");
        }
        List<String> answer = execute(script, keys, arguments);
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
        long now = milliseconds.getAsLong();
        entries.values().removeIf(entry -> entry.expiresAt <= now);
        globals.set("KEYS", toTable(keys));
        globals.set("ARGV", toTable(arguments));
        boolean wasSaved = isSaved(keys);
        LuaValue answer = compiled.computeIfAbsent(script, unknown -> globals.load(change.apply(unknown.source())))
                .call();
        if (!wasSaved && isSaved(keys)) {
            saves++;
        }
        return IntStream.rangeClosed(1, answer.length())
                .mapToObj(index -> answer.get(index).tojstring())
                .toList();
    }

    private boolean isSaved(List<String> keys) {
        Entry lock = entries.get(keys.get(0));
        return lock != null && lock.fields.getOrDefault("", "").startsWith("+");
    }

    private static LuaTable toTable(List<String> values) {
        return LuaValue.listOf(values.stream().map(LuaValue::valueOf).toArray(LuaValue[]::new));
    }

    private LuaValue runCommand(String name, Varargs arguments) {
        String key = arguments.narg() > 1 ? arguments.arg(2).tojstring() : "";
        Command command = commands.get(name);
        if (command == null) {
            throw new IllegalArgumentException("Unknown command " + name);
        }
        return command.run(key, entries.get(key), arguments);
    }

    private void addCommandsForReading() {
        commands.put("TIME", (key, entry, arguments) -> {
            long now = milliseconds.getAsLong();
            return toTable(List.of(Long.toString(now / 1_000), Long.toString(now % 1_000 * 1_000)));
        });
        commands.put("GET", (key, entry, arguments) -> field(entry, LuaValue.valueOf("")));
        commands.put("HGET", (key, entry, arguments) -> field(entry, arguments.arg(3)));
        commands.put(
                "HMGET",
                (key, entry, arguments) -> LuaValue.listOf(
                        new LuaValue[] {field(entry, arguments.arg(3)), field(entry, arguments.arg(4))}));
        commands.put("PTTL", (key, entry, arguments) -> LuaValue.valueOf(timeLeft(entry)));
    }

    private void addCommandsForWriting() {
        commands.put("DEL", (key, entry, arguments) -> LuaValue.valueOf(entries.remove(key) == null ? 0 : 1));
        commands.put("PEXPIRE", (key, entry, arguments) -> {
            entry.expiresAt = milliseconds.getAsLong() + arguments.arg(3).tolong();
            return LuaValue.ONE;
        });
        commands.put("PEXPIREAT", (key, entry, arguments) -> {
            entry.expiresAt = arguments.arg(3).tolong();
            return LuaValue.ONE;
        });
        commands.put("SET", (key, entry, arguments) -> {
            requireExpiry(arguments.arg(4).tojstring());
            long expiresAt = milliseconds.getAsLong() + arguments.arg(5).tolong();
            entries.put(key, new Entry(Map.of("", arguments.arg(3).tojstring()), expiresAt));
            return LuaValue.valueOf("OK");
        });
        commands.put("HSET", (key, entry, arguments) -> {
            Map<String, String> fields = new TreeMap<>();
            for (int index = 3; index < arguments.narg(); index += 2) {
                fields.put(
                        arguments.arg(index).tojstring(),
                        arguments.arg(index + 1).tojstring());
            }
            entries.put(key, new Entry(fields, Long.MAX_VALUE));
            return LuaValue.ONE;
        });
    }

    // A sorted set has a field for each member, with its score.
    private void addCommandsForSortedSets() {
        commands.put("ZADD", (key, entry, arguments) -> {
            Entry set = entry == null ? new Entry(new TreeMap<>(), Long.MAX_VALUE) : entry;
            set.fields.put(arguments.arg(4).tojstring(), arguments.arg(3).tojstring());
            entries.put(key, set);
            return LuaValue.ONE;
        });
        commands.put("ZREM", (key, entry, arguments) -> {
            removeMembers(
                    key,
                    entry,
                    member -> member.getKey().equals(arguments.arg(3).tojstring()));
            return LuaValue.ONE;
        });
        commands.put("ZREMRANGEBYSCORE", (key, entry, arguments) -> {
            long until = arguments.arg(4).tolong();
            removeMembers(key, entry, member -> Long.parseLong(member.getValue()) <= until);
            return LuaValue.ONE;
        });
        commands.put("ZRANGEBYSCORE", (key, entry, arguments) -> {
            long after = Long.parseLong(arguments.arg(3).tojstring().substring(1));
            Map<String, String> members = entry == null ? Map.of() : entry.fields;
            return toTable(members.entrySet().stream()
                    .filter(member -> Long.parseLong(member.getValue()) > after)
                    .map(Map.Entry::getKey)
                    .limit(arguments.arg(7).tolong())
                    .toList());
        });
    }

    private void removeMembers(String key, Entry set, Predicate<Map.Entry<String, String>> which) {
        if (set != null) {
            set.fields.entrySet().removeIf(which);
            if (set.fields.isEmpty()) {
                entries.remove(key);
            }
        }
    }

    private long timeLeft(Entry entry) {
        if (entry == null) {
            return -2;
        }
        return entry.expiresAt == Long.MAX_VALUE ? -1 : entry.expiresAt - milliseconds.getAsLong();
    }

    private static void requireExpiry(String option) {
        if (!"PX".equals(option)) {
            throw new IllegalArgumentException("Every key has to expire");
        }
    }

    private static LuaValue field(Entry entry, LuaValue name) {
        String value = entry == null ? null : entry.fields.get(name.tojstring());
        return value == null ? LuaValue.FALSE : LuaValue.valueOf(value);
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
        entries.clear();
    }

    /** Gets the first key, what is there now, and everything that the script passed. */
    private interface Command {
        LuaValue run(String key, Entry entry, Varargs arguments);
    }

    /** A value with its expiry. A simple text has the field "". */
    public static final class Entry {

        public final Map<String, String> fields;
        public long expiresAt;

        Entry(Map<String, String> fields, long expiresAt) {
            this.fields = fields;
            this.expiresAt = expiresAt;
        }
    }
}
