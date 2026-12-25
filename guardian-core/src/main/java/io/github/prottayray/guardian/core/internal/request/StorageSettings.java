package io.github.prottayray.guardian.core.internal.request;

import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.cookie.RunCookies;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.redis.RunStores;

/**
 * How this application keeps runs.
 *
 * @param maxContextInRedis the largest context in Redis, in bytes of JSON
 */
public record StorageSettings(KeyRing keyRing, CookieSettings cookies, RunStores stores, int maxContextInRedis) {

    RunStorage forScope(KeyScope scope) {
        RunCookies runCookies = new RunCookies(cookies, keyRing, scope);
        return new RunStorage(runCookies, stores.forScope(scope), new ContextSize(runCookies, maxContextInRedis));
    }
}
