package io.github.prottayray.guardian.spring.boot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;

// So that nobody forgets it. Runs at every start, also when the application creates its beans only when it needs them.
@ConditionalOnWebApplication
@ConditionalOnSwitch(on = false)
class SwitchedOffWarning implements BeanFactoryPostProcessor {

    private static final Logger LOG = LoggerFactory.getLogger(SwitchedOffWarning.class);

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beans) {
        LOG.warn("Guardian is switched off by the property guardian.enabled. No request is checked, and FlowContext has"
                + " no values. Other services of a flow still enforce it, and block users who did a stage here. Remove"
                + " the property and restart as soon as the reason for it is gone");
    }
}
