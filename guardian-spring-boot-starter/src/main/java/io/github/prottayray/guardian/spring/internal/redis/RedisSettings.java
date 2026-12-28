package io.github.prottayray.guardian.spring.internal.redis;

import io.lettuce.core.RedisURI;
import io.lettuce.core.SslOptions;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

// ssl has own certificates, and is null for those that Java trusts. timeout is how long a request waits for one answer.
public record RedisSettings(RedisURI address, @Nullable SslOptions ssl, Duration connectTimeout, Duration timeout) {

    // The address only, without the password and without the options that Lettuce adds.
    @Override
    public String toString() {
        return address.toString().split("[?]", 2)[0];
    }
}
