package io.github.prottayray.guardian.spring.boot;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Conditional;

// Whether guardian.enabled switches Guardian on or off. Everything that depends on the property uses this.
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Conditional(SwitchCondition.class)
@interface ConditionalOnSwitch {

    boolean on();
}
