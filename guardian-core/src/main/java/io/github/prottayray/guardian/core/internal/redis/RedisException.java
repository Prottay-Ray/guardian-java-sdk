package io.github.prottayray.guardian.core.internal.redis;

import java.io.Serial;

/** Redis did not do what it should. The message continues "Redis", and contains neither keys nor values. */
public final class RedisException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    public RedisException(String message) {
        super(message);
    }
}
