package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ServerConnection;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Chooses where the configuration is saved. */
final class ConfigurationStores {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationStores.class);

    private ConfigurationStores() {}

    static @Nullable ConfigurationStore create(
            GuardianProperties.Configuration configuration, GuardianSettings settings, RedisStores stores) {
        ServerConnection connection = settings.connection();
        ConfigurationFormat format =
                new ConfigurationFormat(settings.keyRing(), connection.serviceName(), connection.audienceId());
        if (configuration.file() != null) {
            return new ConfigurationFile(configuration.file(), format);
        }
        // The credential belongs to one service in one environment, which is not known yet when the application starts.
        String name = connection.credentialId() + ":" + Objects.requireNonNullElse(connection.audienceId(), "");
        ConfigurationStore onServerSide =
                stores.configurationStore(format, name).orElse(null);
        if (onServerSide == null) {
            LOG.info(
                    "The Guardian configuration is not saved, so this application cannot start while"
                            + " guardian-server is down or refuses its credential. Set guardian.configuration.file to change this");
        }
        return onServerSide;
    }
}
