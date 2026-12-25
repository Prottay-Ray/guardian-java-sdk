package io.github.prottayray.guardian.spring.boot;

import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.DecisionLog;
import io.github.prottayray.guardian.spring.FlowRefusalListener;
import io.github.prottayray.guardian.spring.internal.RefusalDispatcher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sets up who hears what flows say about requests. */
@Configuration(proxyBeanMethods = false)
class DecisionConfiguration {

    @Bean
    LimitedLog guardianLimitedLog() {
        return new LimitedLog().start();
    }

    @Bean
    DecisionLog guardianDecisionLog(LimitedLog log) {
        return new DecisionLog(log);
    }

    @Bean
    RefusalDispatcher guardianRefusalDispatcher(ObjectProvider<FlowRefusalListener> listeners) {
        return new RefusalDispatcher(listeners.orderedStream().toList());
    }
}
