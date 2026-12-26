package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.spring.internal.TimeListener;
import io.github.prottayray.guardian.spring.internal.redis.LettuceScripts;
import io.github.prottayray.guardian.spring.internal.redis.RedisSettings;
import io.github.prottayray.guardian.spring.internal.redis.TimedScripts;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SslOptions;
import java.net.URI;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.util.StringUtils;

/** Connects to the Redis of Guardian. Only loaded when Lettuce is there. */
final class RedisFactory {

    private static final int DEFAULT_SENTINEL_PORT = 26_379;
    private static final String CLIENT_NAME = "guardian";

    private final GuardianProperties.Redis properties;

    private RedisFactory(GuardianProperties.Redis properties) {
        this.properties = properties;
    }

    /** The properties were checked before. */
    static RedisStores create(
            GuardianProperties.Redis properties,
            KeyRing keyRing,
            @Nullable SslBundles bundles,
            TimeListener times,
            LimitedLog log) {
        RedisFactory factory = new RedisFactory(properties);
        RedisSettings settings = new RedisSettings(
                factory.address(), factory.ssl(bundles), properties.connectTimeout(), properties.timeout());
        return RedisStores.in(new TimedScripts(LettuceScripts.connect(settings), times), keyRing, log);
    }

    private RedisURI address() {
        RedisURI address = StringUtils.hasText(properties.url()) ? RedisURI.create(properties.url()) : fromParts();
        address.setClientName(CLIENT_NAME);
        address.setTimeout(properties.timeout());
        if (properties.ssl().isEnabled()) {
            address.setSsl(true);
            address.getSentinels().forEach(sentinel -> sentinel.setSsl(true));
        }
        return address;
    }

    private RedisURI fromParts() {
        RedisURI.Builder builder = RedisURI.builder().withDatabase(properties.database());
        GuardianProperties.Sentinel sentinel = properties.sentinel();
        if (StringUtils.hasText(sentinel.master())) {
            builder.withSentinelMasterId(sentinel.master());
            sentinel.nodes().forEach(node -> builder.withSentinel(sentinelAddress(node, sentinel)));
        } else {
            builder.withHost(String.valueOf(properties.host())).withPort(properties.port());
        }
        authenticate(builder, properties.username(), properties.password());
        return builder.build();
    }

    private static RedisURI sentinelAddress(String node, GuardianProperties.Sentinel sentinel) {
        URI parsed = URI.create("redis://" + node);
        RedisURI.Builder builder = RedisURI.builder()
                .withHost(parsed.getHost())
                .withPort(parsed.getPort() < 0 ? DEFAULT_SENTINEL_PORT : parsed.getPort());
        authenticate(builder, sentinel.username(), sentinel.password());
        return builder.build();
    }

    private static void authenticate(RedisURI.Builder builder, @Nullable String username, @Nullable String password) {
        if (!StringUtils.hasText(password)) {
            return;
        }
        if (StringUtils.hasText(username)) {
            builder.withAuthentication(username, password);
        } else {
            builder.withPassword(password.toCharArray());
        }
    }

    private @Nullable SslOptions ssl(@Nullable SslBundles bundles) {
        String name = properties.ssl().bundle();
        if (!StringUtils.hasText(name) || bundles == null) {
            return null;
        }
        SslBundle bundle = bundles.getBundle(name);
        return SslOptions.builder()
                .keyManager(bundle.getManagers().getKeyManagerFactory())
                .trustManager(bundle.getManagers().getTrustManagerFactory())
                .build();
    }
}
