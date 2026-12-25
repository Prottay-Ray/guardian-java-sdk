package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Chooses where the configuration is saved. */
final class ConfigurationStores {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationStores.class);

    private ConfigurationStores() {}

    static @Nullable ConfigurationStore create(
            GuardianProperties.Configuration configuration, GuardianSettings settings) {
        if (configuration.file() == null) {
            LOG.info("The Guardian configuration is not saved, so this application cannot start while"
                    + " guardian-server is down. Set guardian.configuration.file to change this");
            return null;
        }
        return new ConfigurationFile(
                configuration.file(),
                settings.keyRing(),
                settings.connection().serviceName(),
                settings.connection().audienceId());
    }
}
