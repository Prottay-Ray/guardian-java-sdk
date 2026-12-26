package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.spring.internal.health.GuardianHealth;
import io.github.prottayray.guardian.spring.internal.health.SpringBoot3Health;
import org.springframework.boot.actuate.autoconfigure.health.ConditionalOnEnabledHealthIndicator;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Adds Guardian to the health endpoint of Spring Boot 3. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(HealthIndicator.class)
class SpringBoot3HealthConfiguration {

    // Not on the class, because the condition itself is missing in an application without this version.
    @Bean
    @ConditionalOnEnabledHealthIndicator("guardian")
    SpringBoot3Health guardianHealthIndicator(ConfigurationRefresher refresher, RedisStores stores) {
        return new SpringBoot3Health(new GuardianHealth(refresher, stores));
    }
}
