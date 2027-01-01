package io.github.prottayray.guardian.spring.test.internal;

import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;

// Only those that the scripts use.
final class MemoryCommands {

    private static final int MILLISECONDS = 1_000;
    // The answer of PTTL for a key that does not exist.
    private static final long MISSING = -2;
    // What a script passes: first the name of the command, then the key, then everything else.
    private static final int KEY = 2;
    private static final int THIRD = 3;
    private static final int FOURTH = 4;
    private static final int FIFTH = 5;
    private static final int LIMIT = 7;

    private final Map<String, MemoryEntry> entries;
    private final InstantSource time;
    private final Map<String, Command> commands = new HashMap<>();

    MemoryCommands(Map<String, MemoryEntry> entries, InstantSource time) {
        this.entries = entries;
        this.time = time;
        addCommandsForReading();
        addCommandsForWriting();
        addCommandsForSortedSets();
    }

    LuaValue run(Varargs arguments) {
        String name = arguments.arg1().tojstring();
        String key = arguments.narg() > 1 ? arguments.arg(KEY).tojstring() : "";
        Command command = commands.get(name);
        if (command == null) {
            throw new IllegalArgumentException("Unknown command " + name);
        }
        return command.run(key, entries.get(key), arguments);
    }

    static LuaTable toTable(List<String> values) {
        return LuaValue.listOf(values.stream().map(LuaValue::valueOf).toArray(LuaValue[]::new));
    }

    private void addCommandsForReading() {
        commands.put("TIME", (key, entry, arguments) -> {
            long now = time.millis();
            return toTable(
                    List.of(Long.toString(now / MILLISECONDS), Long.toString(now % MILLISECONDS * MILLISECONDS)));
        });
        commands.put("GET", (key, entry, arguments) -> field(entry, LuaValue.valueOf("")));
        commands.put("HGET", (key, entry, arguments) -> field(entry, arguments.arg(THIRD)));
        commands.put(
                "HMGET",
                (key, entry, arguments) -> LuaValue.listOf(
                        new LuaValue[] {field(entry, arguments.arg(THIRD)), field(entry, arguments.arg(FOURTH))}));
        commands.put("HGETALL", (key, entry, arguments) -> {
            List<String> all = new ArrayList<>();
            if (entry != null) {
                entry.fields().forEach((name, value) -> all.addAll(List.of(name, value)));
            }
            return toTable(all);
        });
        commands.put("PTTL", (key, entry, arguments) -> LuaValue.valueOf(timeLeft(entry)));
    }

    private void addCommandsForWriting() {
        commands.put("DEL", (key, entry, arguments) -> LuaValue.valueOf(entries.remove(key) == null ? 0 : 1));
        commands.put(
                "PEXPIRE",
                (key, entry, arguments) ->
                        expireAt(entry, time.millis() + arguments.arg(THIRD).tolong()));
        commands.put(
                "PEXPIREAT",
                (key, entry, arguments) -> expireAt(entry, arguments.arg(THIRD).tolong()));
        commands.put("SET", (key, entry, arguments) -> {
            if (!"PX".equals(arguments.arg(FOURTH).tojstring())) {
                throw new IllegalArgumentException("Every key has to expire");
            }
            long expiresAt = time.millis() + arguments.arg(FIFTH).tolong();
            entries.put(key, new MemoryEntry(Map.of("", arguments.arg(THIRD).tojstring()), expiresAt));
            return LuaValue.valueOf("OK");
        });
        commands.put("HSET", (key, entry, arguments) -> {
            Map<String, String> fields = entries.computeIfAbsent(
                            key, name -> new MemoryEntry(Map.of(), MemoryEntry.NEVER))
                    .fields();
            for (int index = THIRD; index < arguments.narg(); index += 2) {
                fields.put(
                        arguments.arg(index).tojstring(),
                        arguments.arg(index + 1).tojstring());
            }
            return LuaValue.ONE;
        });
    }

    // A sorted set has a field for each member, with its score.
    private void addCommandsForSortedSets() {
        commands.put("ZADD", (key, entry, arguments) -> {
            entries.computeIfAbsent(key, name -> new MemoryEntry(Map.of(), MemoryEntry.NEVER))
                    .fields()
                    .put(arguments.arg(FOURTH).tojstring(), arguments.arg(THIRD).tojstring());
            return LuaValue.ONE;
        });
        commands.put("ZREM", (key, entry, arguments) -> {
            String wanted = arguments.arg(THIRD).tojstring();
            removeMembers(key, entry, member -> member.getKey().equals(wanted));
            return LuaValue.ONE;
        });
        commands.put("ZREMRANGEBYSCORE", (key, entry, arguments) -> {
            long until = arguments.arg(FOURTH).tolong();
            removeMembers(key, entry, member -> Long.parseLong(member.getValue()) <= until);
            return LuaValue.ONE;
        });
        commands.put("ZRANGEBYSCORE", (key, entry, arguments) -> {
            // It begins with a bracket, which excludes the number itself.
            long after = Long.parseLong(arguments.arg(THIRD).tojstring().substring(1));
            Map<String, String> members = entry == null ? Map.of() : entry.fields();
            return toTable(members.entrySet().stream()
                    .filter(member -> Long.parseLong(member.getValue()) > after)
                    .map(Map.Entry::getKey)
                    .limit(arguments.arg(LIMIT).tolong())
                    .toList());
        });
    }

    private void removeMembers(String key, @Nullable MemoryEntry set, Predicate<Map.Entry<String, String>> which) {
        if (set != null) {
            set.fields().entrySet().removeIf(which);
            if (set.fields().isEmpty()) {
                entries.remove(key);
            }
        }
    }

    // Like Redis, this does nothing when there is no such key.
    private static LuaValue expireAt(@Nullable MemoryEntry entry, long time) {
        if (entry == null) {
            return LuaValue.ZERO;
        }
        entry.expireAt(time);
        return LuaValue.ONE;
    }

    private long timeLeft(@Nullable MemoryEntry entry) {
        if (entry == null) {
            return MISSING;
        }
        return entry.expiresAt() == MemoryEntry.NEVER ? -1 : entry.expiresAt() - time.millis();
    }

    private static LuaValue field(@Nullable MemoryEntry entry, LuaValue name) {
        String value = entry == null ? null : entry.fields().get(name.tojstring());
        return value == null ? LuaValue.FALSE : LuaValue.valueOf(value);
    }

    @FunctionalInterface
    private interface Command {
        LuaValue run(String key, @Nullable MemoryEntry entry, Varargs arguments);
    }
}
