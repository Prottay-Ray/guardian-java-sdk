package io.github.prottayray.guardian.spring.boot;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

/** Checks the properties below {@code guardian.redis}. No message contains a password. */
final class RedisPropertiesCheck {

    private static final String PREFIX = "guardian.redis.";
    private static final List<String> SCHEMES = List.of("redis", "rediss", "redis-sentinel", "rediss-sentinel");
    private static final int LARGEST_PORT = 65_535;
    private static final Duration LONGEST_TIMEOUT = Duration.ofSeconds(10);
    private static final DataSize LARGEST_CONTEXT = DataSize.ofMegabytes(1);

    private final GuardianProperties.Redis redis;
    private final PropertyChecker checker;

    private RedisPropertiesCheck(GuardianProperties.Redis redis, PropertyChecker checker) {
        this.redis = redis;
        this.checker = checker;
    }

    static void check(GuardianProperties.Redis redis, @Nullable SslBundles bundles, PropertyChecker checker) {
        if (redis.isConfigured()) {
            new RedisPropertiesCheck(redis, checker).check(bundles);
        }
    }

    private void check(@Nullable SslBundles bundles) {
        if (!ClassUtils.isPresent("io.lettuce.core.RedisClient", null)) {
            report(
                    "url",
                    "or guardian.redis.host is set, but the Redis client is missing. Add the dependency"
                            + " io.lettuce:lettuce-core. Spring Boot knows its version");
        }
        checkAddress();
        requireBetween("connect-timeout", redis.connectTimeout());
        requireBetween("timeout", redis.timeout());
        if (redis.maxContextSize().toBytes() < 1 || redis.maxContextSize().compareTo(LARGEST_CONTEXT) > 0) {
            report("max-context-size", "must be between 1B and " + LARGEST_CONTEXT.toKilobytes() + "KB");
        }
        String bundle = redis.ssl().bundle();
        if (StringUtils.hasText(bundle)
                && (bundles == null || !bundles.getBundleNames().contains(bundle))) {
            report("ssl.bundle", "is \"" + bundle + "\", but there is no such bundle below spring.ssl.bundle");
        }
    }

    private void checkAddress() {
        boolean hasSentinel = StringUtils.hasText(redis.sentinel().master());
        if (StringUtils.hasText(redis.url())) {
            if (!isAddress(redis.url())) {
                report("url", "is not valid. Write it like rediss://user:password@redis.example.com:6379");
            }
            if (StringUtils.hasText(redis.host()) || hasSentinel) {
                report("url", "is set together with guardian.redis.host or guardian.redis.sentinel. Use only one");
            }
            return;
        }
        if (redis.port() < 1 || redis.port() > LARGEST_PORT) {
            report("port", "must be between 1 and " + LARGEST_PORT);
        }
        if (redis.database() < 0) {
            report("database", "must not be negative");
        }
        if (hasSentinel) {
            checkSentinel();
        }
    }

    private void checkSentinel() {
        List<String> nodes = redis.sentinel().nodes();
        if (nodes.isEmpty()) {
            report("sentinel.nodes", "is missing. List the Sentinels, such as sentinel-1:26379,sentinel-2:26379");
        }
        nodes.stream()
                .filter(node -> !isAddress("redis://" + node))
                .forEach(node -> report("sentinel.nodes", "contains \"" + node + "\", which is not a host and a port"));
    }

    private static boolean isAddress(String text) {
        try {
            URI address = new URI(text);
            // Several Sentinels in one address have no single host.
            return address.getScheme() != null
                    && SCHEMES.contains(address.getScheme())
                    && (address.getHost() != null || address.getScheme().endsWith("-sentinel"));
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    private void requireBetween(String name, Duration value) {
        if (value.toMillis() < 1 || value.compareTo(LONGEST_TIMEOUT) > 0) {
            report(name, "must be between 1ms and " + LONGEST_TIMEOUT.toSeconds() + "s");
        }
    }

    private void report(String name, String problem) {
        checker.report(PREFIX + name, problem);
    }
}
