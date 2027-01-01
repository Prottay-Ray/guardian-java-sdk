package io.github.prottayray.guardian.spring.boot;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.convert.ConversionException;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/*
 * Reads the property as Spring reads every Boolean. With @ConditionalOnProperty, all values except "false" would leave
 * Guardian on, also "off".
 */
final class SwitchCondition extends SpringBootCondition {

    private static final String PROPERTY = "guardian.enabled";

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean expected =
                metadata.getAnnotations().get(ConditionalOnSwitch.class).getBoolean("on");
        boolean isOn = isOn(context.getEnvironment());
        return new ConditionOutcome(isOn == expected, PROPERTY + " switches Guardian " + (isOn ? "on" : "off"));
    }

    private static boolean isOn(Environment environment) {
        String text = environment.getProperty(PROPERTY);
        if (text == null) {
            return true;
        }
        Boolean value = toBoolean(environment);
        if (value == null) {
            throw new InvalidPropertiesException(
                    List.of("- " + PROPERTY + " has the value \"" + text + "\". Set it to true or false"));
        }
        return value;
    }

    // Null when it is neither true nor false.
    private static @Nullable Boolean toBoolean(Environment environment) {
        try {
            return environment.getProperty(PROPERTY, Boolean.class);
        } catch (ConversionException exception) {
            return null;
        }
    }
}
