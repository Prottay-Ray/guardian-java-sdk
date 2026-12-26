package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.spring.internal.health.GuardianHealth;
import io.github.prottayray.guardian.spring.internal.health.SpringBoot4Health;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.health.autoconfigure.contributor.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Adds Guardian to the health endpoint of Spring Boot 4, which has other types for it. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(HealthIndicator.class)
class SpringBoot4HealthConfiguration {

    // Not on the class, because the condition itself is missing in an application without this version.
    @Bean
    @ConditionalOnEnabledHealthIndicator("guardian")
    SpringBoot4Health guardianHealthIndicator(ConfigurationRefresher refresher, RedisStores stores) {
        return new SpringBoot4Health(new GuardianHealth(refresher, stores));
    }
}
