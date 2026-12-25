package io.github.prottayray.guardian.spring.internal.redis;

import io.lettuce.core.RedisURI;
import io.lettuce.core.SslOptions;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * How to reach the Redis of Guardian.
 *
 * @param ssl own certificates, null for those that Java trusts
 * @param timeout how long a request waits for one answer
 */
public record RedisSettings(RedisURI address, @Nullable SslOptions ssl, Duration connectTimeout, Duration timeout) {

    /** The address only, without the password and without the options that Lettuce adds. */
    @Override
    public String toString() {
        return address.toString().split("[?]", 2)[0];
    }
}
