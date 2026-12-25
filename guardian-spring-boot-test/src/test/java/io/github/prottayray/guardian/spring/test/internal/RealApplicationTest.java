package io.github.prottayray.guardian.spring.test.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.PrintWriter;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** Somebody added the module to an application instead of only to its tests. */
class RealApplicationTest {

    @Test
    void whenApplicationHasNoSettings_thenItDoesNotStartWithThoseOfTests() {
        Throwable problem = catchThrowable(() -> start("--spring.application.name=shop"));

        StringWriter trace = new StringWriter();
        problem.printStackTrace(new PrintWriter(trace));
        assertThat(trace.toString()).contains("guardian.server-url");
    }

    @Test
    void whenGuardianIsOff_thenNothingOfTestsIsThere() {
        try (ConfigurableApplicationContext context = start("--guardian.enabled=false")) {
            assertThat(context.getBeanDefinitionNames()).noneMatch(name -> name.startsWith("guardianTest"));
            assertThat(context.getEnvironment().getPropertySources())
                    .noneMatch(source -> source.getName().equals("Guardian in tests"));
        }
    }

    private static ConfigurableApplicationContext start(String... arguments) {
        SpringApplication application = new SpringApplication(ExampleApplication.Nothing.class);
        application.setDefaultProperties(java.util.Map.of("server.port", 0, "server.address", "127.0.0.1"));
        return application.run(arguments);
    }
}
