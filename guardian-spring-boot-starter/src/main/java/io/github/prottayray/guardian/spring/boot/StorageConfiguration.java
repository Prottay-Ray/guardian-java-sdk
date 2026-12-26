package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.spring.internal.TimeListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sets up where runs are kept. */
@Configuration(proxyBeanMethods = false)
class StorageConfiguration {

    @Bean
    RedisStores guardianRunStores(
            GuardianProperties properties,
            GuardianSettings settings,
            ObjectProvider<SslBundles> bundles,
            ObjectProvider<TimeListener> times,
            LimitedLog log) {
        return properties.redis().isConfigured()
                ? RedisFactory.create(
                        properties.redis(),
                        settings.keyRing(),
                        bundles.getIfAvailable(),
                        times.getIfAvailable(() -> TimeListener.NONE),
                        log)
                : RedisStores.none();
    }

    @Bean
    StorageSettings guardianStorageSettings(
            GuardianProperties properties, GuardianSettings settings, RedisStores stores) {
        int maxServerSideContext = (int) properties.redis().maxContextSize().toBytes();
        return new StorageSettings(settings.keyRing(), settings.cookies(), stores, maxServerSideContext);
    }
}
