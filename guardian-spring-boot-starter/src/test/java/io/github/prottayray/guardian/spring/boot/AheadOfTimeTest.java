package io.github.prottayray.guardian.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import io.github.prottayray.guardian.spring.TestApplication;
import java.io.IOException;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.aot.test.generate.TestGenerationContext;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.aot.ApplicationContextAotGenerator;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.test.tools.CompileWithForkedClassLoader;
import org.springframework.core.test.tools.TestCompiler;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.GenericWebApplicationContext;

// Starts applications as a native image does, whose beans were chosen when it was built.
@CompileWithForkedClassLoader
@ExtendWith(OutputCaptureExtension.class)
class AheadOfTimeTest {

    private static final String WARNING = "Guardian is still on, although guardian.enabled says that it is off.";

    private FakeGuardianServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = FakeGuardianServer.start();
        server.publish(SampleFlow.of(1, 10));
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void whenSwitchedOffAfterTheBuild_thenWarningSaysThatGuardianIsStillOn(CapturedOutput output) {
        buildAndStart("off", application -> {
            assertThat(application.containsBean("guardianFilter")).isTrue();
            assertThat(output).containsOnlyOnce(WARNING);
        });
    }

    @Test
    void whenSwitchStaysOn_thenThereIsNoWarning(CapturedOutput output) {
        buildAndStart("true", application -> {
            assertThat(application.containsBean("guardianFilter")).isTrue();
            assertThat(output).doesNotContain(WARNING);
        });
    }

    private void buildAndStart(String enabledAtStart, Consumer<GenericApplicationContext> check) {
        TestGenerationContext generated = new TestGenerationContext();
        GenericApplicationContext built = newApplication("true");
        new AnnotatedBeanDefinitionReader(built).register(GuardianAutoConfiguration.class);
        new ApplicationContextAotGenerator().processAheadOfTime(built, generated);
        generated.writeGeneratedContent();

        TestCompiler.forSystem().with(generated).compile(compiled -> {
            try (GenericApplicationContext started = newApplication(enabledAtStart)) {
                startWith(compiled.getInstance(ApplicationContextInitializer.class), started);
                check.accept(started);
            }
        });
    }

    // Spring generates it for every kind of context.
    @SuppressWarnings("unchecked")
    private static void startWith(ApplicationContextInitializer<?> generated, GenericApplicationContext application) {
        ((ApplicationContextInitializer<GenericApplicationContext>) generated).initialize(application);
        application.refresh();
    }

    private GenericApplicationContext newApplication(String enabled) {
        GenericApplicationContext application = new GenericWebApplicationContext(new MockServletContext());
        application
                .getEnvironment()
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "test",
                        Map.of(
                                "guardian.enabled",
                                enabled,
                                "spring.application.name",
                                FakeGuardianServer.SERVICE_NAME,
                                "guardian.server-url",
                                server.url().toString(),
                                "guardian.credential-id",
                                FakeGuardianServer.CREDENTIAL_ID,
                                "guardian.credential-secret",
                                FakeGuardianServer.SECRET,
                                "guardian.keys.k1",
                                TestApplication.randomKey())));
        return application;
    }
}
