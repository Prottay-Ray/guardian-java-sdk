package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.request.DecisionLog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sets up who hears what flows say about requests. */
@Configuration(proxyBeanMethods = false)
class DecisionConfiguration {

    @Bean
    DecisionLog guardianDecisionLog() {
        return new DecisionLog().start();
    }
}
