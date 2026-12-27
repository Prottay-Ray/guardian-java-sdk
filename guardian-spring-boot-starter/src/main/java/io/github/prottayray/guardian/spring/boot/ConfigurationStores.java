package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.client.ServerConnection;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFile;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationFormat;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationStore;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Chooses where the configuration is saved. */
final class ConfigurationStores {

    private static final Logger LOG = LoggerFactory.getLogger(ConfigurationStores.class);

    private ConfigurationStores() {}

    /** The file comes first, because reading it does not need a network. */
    static List<ConfigurationStore> create(
            GuardianProperties.Configuration configuration, GuardianSettings settings, RedisStores stores) {
        ServerConnection connection = settings.connection();
        ConfigurationFormat format = new ConfigurationFormat(
                settings.keyRing(), connection.serviceName(), connection.audienceId(), connection.credentialId());
        List<ConfigurationStore> places = new ArrayList<>();
        if (configuration.file() != null) {
            places.add(new ConfigurationFile(configuration.file(), format));
        }
        stores.configurationStore(format).ifPresent(places::add);
        if (places.isEmpty()) {
            LOG.info(
                    "The Guardian configuration is not saved, so this application cannot start while"
                            + " guardian-server is down or refuses its credential. Set guardian.configuration.file, or connect a Redis with guardian.redis.host, to change this");
        }
        return List.copyOf(places);
    }
}
