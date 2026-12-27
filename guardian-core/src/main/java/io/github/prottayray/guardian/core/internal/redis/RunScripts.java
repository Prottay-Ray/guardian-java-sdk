package io.github.prottayray.guardian.core.internal.redis;

/**
 * What Guardian does in Redis. Decisions 14, 15, 27 and 30 explain the rules.
 *
 * <p>All scripts except {@link #FIND} begin with the same three keys:
 *
 * <ol>
 *   <li>The lock: the owner while a request has it, and for a moment after saving a plus sign and the last owner.
 *   <li>The run: a hash with its revision and the encrypted run.
 *   <li>The marker: how often the run moved to Redis.
 * </ol>
 */
final class RunScripts {

    static final String OK = "OK";
    static final String BUSY = "BUSY";
    static final String MISSING = "MISSING";
    static final String OUTDATED = "OUTDATED";

    /** Keeps the run and its marker for as long as the lock, so that they cannot expire while the handler runs. */
    static final String KEEP = """
            local function keep(ms)
              for i = 2, 3 do
                local left = redis.call('PTTL', KEYS[i])
                if left >= 0 and left < ms then redis.call('PEXPIRE', KEYS[i], ms) end
              end
            end
            """;

    /**
     * Arguments: owner, milliseconds of the lock, and then either nothing for a new run, "open" for a run in Redis, or
     * "enter" with the visit number and the end of the stay in the cookie. Answers with the time of Redis, and for a
     * run in Redis with its revision and content, also when another request has it.
     *
     * <p>A run that cannot enter is only outdated when the marker proves that it has moved on. When the stay is over and
     * the marker is gone, or Redis has lost it, nobody knows, and the run is missing.
     */
    static final Script LOCK = Script.of(KEEP + """
            local time = redis.call('TIME')
            local now = string.format('%.0f', time[1] * 1000 + math.floor(time[2] / 1000))
            if ARGV[3] == 'enter' and (tonumber(now) >= tonumber(ARGV[5])
                or (redis.call('GET', KEYS[3]) or '0') ~= ARGV[4]) then
              local moved = tonumber(redis.call('GET', KEYS[3]) or '0') > tonumber(ARGV[4])
              return {moved and 'OUTDATED' or 'MISSING', now}
            end
            local run = {}
            if ARGV[3] == 'open' then run = redis.call('HMGET', KEYS[2], 'revision', 'run') end
            local owner = redis.call('GET', KEYS[1])
            if owner and string.sub(owner, 1, 1) ~= '+' then return {'BUSY', now, run[1] or '', run[2] or ''} end
            if ARGV[3] == 'open' and (not run[1] or not run[2]) then return {'MISSING', now} end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            keep(tonumber(ARGV[2]))
            return {'OK', now, run[1] or '', run[2] or ''}
            """);

    /** Arguments: owner, milliseconds of the lock. */
    static final Script RENEW = Script.of(KEEP + """
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return {'MISSING'} end
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            keep(tonumber(ARGV[2]))
            return {'OK'}
            """);

    /** Arguments: owner. */
    static final Script RELEASE = Script.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then redis.call('DEL', KEYS[1]) end
            return {'OK'}
            """);

    /**
     * Arguments, each of them empty when it does not apply: owner, revision that the run has to have, visit number that
     * the marker has to have, new revision, new content, its expiry, visit number for the marker, time until which the
     * marker is needed, ID of the run, number of index entries to remove. Without new content, the run is deleted.
     *
     * <p>More keys follow the first three: the index entries that no longer apply, and then those that apply now.
     *
     * <p>It always begins with a delete. After that, Redis accepts the other writes even when it is full, so what the
     * handler did is not lost.
     */
    static final Script SAVE = Script.of("""
            local owner = redis.call('GET', KEYS[1])
            if owner == '+' .. ARGV[1] then return {'OK'} end
            if owner ~= ARGV[1]
                or (redis.call('HGET', KEYS[2], 'revision') or '') ~= ARGV[2]
                or (ARGV[3] ~= '' and (redis.call('GET', KEYS[3]) or '0') ~= ARGV[3]) then
              return {'OUTDATED'}
            end
            redis.call('DEL', KEYS[2])
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            if ARGV[5] ~= '' then
              redis.call('HSET', KEYS[2], 'revision', ARGV[4], 'run', ARGV[5])
              redis.call('PEXPIREAT', KEYS[2], ARGV[6])
            end
            local added = 4 + tonumber(ARGV[10])
            for i = 4, #KEYS do
              if i < added then
                redis.call('ZREM', KEYS[i], ARGV[9])
              else
                redis.call('ZREMRANGEBYSCORE', KEYS[i], '-inf', string.format('%.0f', now))
                redis.call('ZADD', KEYS[i], ARGV[6], ARGV[9])
                if redis.call('PTTL', KEYS[i]) < tonumber(ARGV[6]) - now then
                  redis.call('PEXPIREAT', KEYS[i], ARGV[6])
                end
              end
            end
            if ARGV[7] ~= '' then
              local needed = math.max(tonumber(ARGV[8]) - now, redis.call('PTTL', KEYS[3]), 1)
              redis.call('SET', KEYS[3], ARGV[7], 'PX', string.format('%.0f', needed))
            end
            redis.call('SET', KEYS[1], '+' .. ARGV[1], 'PX', 5000)
            return {'OK'}
            """);

    /**
     * The keys are index entries. Answers for each run with the number of the key and the ID of the run. Two runs of a
     * key are enough to know that there is not exactly one.
     */
    static final Script FIND = Script.of("""
            local time = redis.call('TIME')
            local now = string.format('%.0f', time[1] * 1000 + math.floor(time[2] / 1000))
            local found = {}
            for i = 1, #KEYS do
              local runs = redis.call('ZRANGEBYSCORE', KEYS[i], '(' .. now, '+inf', 'LIMIT', 0, 2)
              for j = 1, #runs do
                found[#found + 1] = tostring(i)
                found[#found + 1] = runs[j]
              end
            end
            return found
            """);

    private RunScripts() {}
}
