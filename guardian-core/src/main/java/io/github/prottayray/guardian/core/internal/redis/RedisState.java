package io.github.prottayray.guardian.core.internal.redis;

public enum RedisState {
    NOT_CONFIGURED,
    AVAILABLE,
    // Guardian connects again in the background.
    DISCONNECTED,
    // It failed several times in a row, and no request got an answer since then. Guardian only asks now and then.
    PAUSED
}
