package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ServerConnection;
import io.github.prottayray.guardian.core.internal.cookie.CookieSettings;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.spring.internal.BodyLimits;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

// The properties after all of them were checked.
record GuardianSettings(ServerConnection connection, KeyRing keyRing, CookieSettings cookies, BodyLimits bodyLimits) {

    private static final Logger LOG = LoggerFactory.getLogger(GuardianSettings.class);
    // A single word such as "com" would not be accepted by any browser.
    private static final Pattern DOMAIN = Pattern.compile("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+");
    private static final DataSize SMALLEST_SIZE = DataSize.ofKilobytes(1);
    private static final DataSize LARGEST_COOKIES = DataSize.ofKilobytes(64);
    private static final DataSize LARGEST_BODY = DataSize.ofMegabytes(16);

    // Throws with all problems at once. The application name is the default for the name of the service.
    static GuardianSettings from(
            GuardianProperties properties, @Nullable String applicationName, @Nullable SslBundles bundles) {
        PropertyChecker checker = new PropertyChecker();
        Optional<KeyRing> keyRing = KeyRingFactory.create(properties, checker);
        CookieSettings cookies = cookies(properties.cookie(), checker);
        BodyLimits limits = new BodyLimits(
                size(
                        checker,
                        "guardian.body.max-request-size",
                        properties.body().maxRequestSize(),
                        LARGEST_BODY),
                size(
                        checker,
                        "guardian.body.max-response-size",
                        properties.body().maxResponseSize(),
                        LARGEST_BODY));
        RedisPropertiesCheck.check(properties.redis(), bundles, checker);
        ServerConnection connection = ConnectionFactory.create(properties, checker, applicationName);
        warnAboutSwitch(properties);
        warnAboutCookies(cookies);
        LOG.info(
                "Fingerprints of the Guardian keys: {}. They have to be the same in all services of a flow",
                keyRing.orElseThrow().fingerprints());
        return new GuardianSettings(connection, keyRing.orElseThrow(), cookies, limits);
    }

    private static CookieSettings cookies(GuardianProperties.Cookie cookie, PropertyChecker checker) {
        return new CookieSettings(
                domain(cookie.domain(), checker),
                cookie.secure(),
                size(checker, "guardian.cookie.max-total-size", cookie.maxTotalSize(), LARGEST_COOKIES),
                size(
                        checker,
                        "guardian.cookie.max-request-headers-size",
                        cookie.maxRequestHeadersSize(),
                        LARGEST_COOKIES));
    }

    private static @Nullable String domain(@Nullable String domain, PropertyChecker checker) {
        if (!StringUtils.hasText(domain)) {
            return null;
        }
        if (!DOMAIN.matcher(domain).matches()) {
            checker.report(
                    "guardian.cookie.domain",
                    "is not a domain. Write it without a port and a protocol, such as example.com");
        }
        return domain;
    }

    private static int size(PropertyChecker checker, String name, DataSize size, DataSize largest) {
        if (size.compareTo(SMALLEST_SIZE) < 0 || size.compareTo(largest) > 0) {
            checker.report(name, "must be between 1KB and " + largest.toKilobytes() + "KB");
        }
        return (int) size.toBytes();
    }

    // SwitchCondition has already read the property, but in a native image when that was built.
    private static void warnAboutSwitch(GuardianProperties properties) {
        if (!properties.enabled()) {
            LOG.warn("Guardian is still on, although guardian.enabled says that it is off. This application was"
                    + " processed ahead of time, as for a native image, and that fixed the property. To stop blocking"
                    + " now, change the flows to MONITOR or switch them off in the console, or set"
                    + " guardian.monitored-flows and restart. To switch Guardian off, build the application again with"
                    + " guardian.enabled=false");
        }
    }

    private static void warnAboutCookies(CookieSettings cookies) {
        if (!cookies.secure()) {
            LOG.warn("guardian.cookie.secure is false. Browsers then send the cookies of Guardian over plain HTTP too."
                    + " Use this only for development");
        }
    }
}
