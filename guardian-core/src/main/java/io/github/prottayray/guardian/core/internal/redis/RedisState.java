package io.github.prottayray.guardian.core.internal.redis;

/** Whether runs can be kept in Redis at the moment. */
public enum RedisState {
    /** The application has no Redis for Guardian. */
    NOT_CONFIGURED,
    AVAILABLE,
    /** There is no connection. Guardian connects again in the background. */
    DISCONNECTED,
    /** It failed several times in a row, and no request got an answer since then. Guardian only asks now and then. */
    PAUSED
}
