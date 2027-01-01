package io.github.prottayray.guardian.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.TestApplication;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class GuardianAutoConfigurationTest {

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
    void whenFourPropertiesAreSet_thenConfigurationIsLoadedAtStartup() {
        guardianApplication()
                .run(context -> assertThat(
                                context.getBean(ConfigurationRefresher.class).current())
                        .get()
                        .satisfies(configuration -> {
                            assertThat(configuration.flow(1)).isPresent();
                            assertThat(configuration.audienceId()).isNull();
                        }));
    }

    @Test
    void whenAudienceIsSet_thenItIsSentToTheServer() {
        guardianApplication()
                .withPropertyValues("guardian.audience-id=team-a")
                .run(context -> assertThat(
                                context.getBean(ConfigurationRefresher.class).current())
                        .get()
                        .satisfies(configuration ->
                                assertThat(configuration.audienceId()).isEqualTo("team-a")));
    }

    @Test
    void whenApplicationStops_thenNothingRunsInTheBackground() {
        guardianApplication().run(context -> assertThat(isRefreshThreadAlive()).isTrue());

        assertThat(waitForEndOfRefreshThread()).isTrue();
    }

    @Test
    void whenContextStopsAndStartsAgain_thenConfigurationIsRefreshedAgain() {
        guardianApplication().run(context -> {
            context.getSourceApplicationContext().stop();
            assertThat(waitForEndOfRefreshThread()).isTrue();
            context.getSourceApplicationContext().start();

            assertThat(context.isRunning()).isTrue();
            assertThat(isRefreshThreadAlive()).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "off", "no", "0", " false "})
    void whenSpringReadsValueAsFalse_thenOnlyTheContextIsThere(String value) {
        guardianApplication()
                .withBean(SimpleMeterRegistry.class)
                .withPropertyValues("guardian.enabled=" + value, "guardian.redis.host=localhost")
                .run(context -> assertThat(context.getBeanDefinitionNames())
                        .filteredOn(name -> name.startsWith("guardian"))
                        .containsExactlyInAnyOrder("guardianFlowContext", "guardianSecretSanitizer"));
        new ReactiveWebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(GuardianAutoConfiguration.class))
                .withPropertyValues("guardian.enabled=" + value)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(FlowContext.class));
        assertThat(server.requests()).isEmpty();
    }

    @Test
    void whenEnvironmentVariableSaysOff_thenGuardianIsSwitchedOff() {
        application()
                .withInitializer(context -> context.getEnvironment()
                        .getPropertySources()
                        .addFirst(new SystemEnvironmentPropertySource(
                                "test-systemEnvironment", Map.of("GUARDIAN_ENABLED", "off"))))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ConfigurationRefresher.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "on", "yes", "1"})
    void whenSpringReadsValueAsTrue_thenGuardianRuns(String value) {
        guardianApplication()
                .withPropertyValues("guardian.enabled=" + value)
                .run(context -> assertThat(context).hasNotFailed().hasBean("guardianFilter"));
    }

    @Test
    void whenApplicationHasNoWebServer_thenOnlyTheContextIsThere() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(GuardianAutoConfiguration.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(FlowContext.class)
                        .doesNotHaveBean(ConfigurationRefresher.class));
    }

    @Test
    void whenConfigurationIsNotRequired_thenApplicationStartsWithoutServer() {
        server.close();

        guardianApplication()
                .withPropertyValues(
                        "guardian.configuration.required=false", "guardian.configuration.startup-timeout=0s")
                .run(context -> assertThat(
                                context.getBean(ConfigurationRefresher.class).current())
                        .isEmpty());
    }

    @Test
    void whenApplicationHasNoLettuce_thenItIsOnlyMissedForRedis() {
        WebApplicationContextRunner withoutLettuce =
                guardianApplication().withClassLoader(new FilteredClassLoader("io.lettuce"));

        withoutLettuce.run(context -> assertThat(context).hasNotFailed());
        withoutLettuce
                .withPropertyValues("guardian.redis.host=localhost")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("Add the dependency io.lettuce:lettuce-core"));
    }

    @Test
    void whenApplicationHasNoSpringSecurity_thenItIsOnlyMissedForOwners() {
        WebApplicationContextRunner withoutSecurity =
                guardianApplication().withClassLoader(new FilteredClassLoader("org.springframework.security"));

        withoutSecurity.run(context -> assertThat(context).hasNotFailed());
        withoutSecurity
                .withPropertyValues("guardian.run.owner=authenticated-user")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining(
                                "guardian.run.owner is authenticated-user, but Spring Security is missing"));
    }

    @Test
    void whenApplicationHasNoActuatorAndNoMicrometer_thenGuardianWorksWithoutThem() {
        guardianApplication()
                .withClassLoader(new FilteredClassLoader(
                        "io.micrometer",
                        "org.springframework.boot.actuate",
                        "org.springframework.boot.health",
                        "org.springframework.boot.micrometer"))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasBean("guardianFilter")
                        .doesNotHaveBean("guardianDecisionMetrics")
                        .doesNotHaveBean("guardianHealthIndicator"));
    }

    @Test
    void whenApplicationHasMicrometerButNoRegistry_thenNothingIsMeasured() {
        guardianApplication()
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasBean("guardianHealthIndicator")
                        .doesNotHaveBean("guardianDecisionMetrics"));
    }

    @Test
    void whenApplicationHasOnlyRegistryWithLazyBeans_thenStateIsStillShown() {
        guardianApplication()
                .withInitializer(context ->
                        context.addBeanFactoryPostProcessor(new LazyInitializationBeanFactoryPostProcessor()))
                .withBean(SimpleMeterRegistry.class)
                .run(context -> assertThat(context.getBean(SimpleMeterRegistry.class)
                                .get("guardian.configuration.refreshes")
                                .tag("result", "succeeded")
                                .functionCounter()
                                .count())
                        .isPositive());
    }

    @Test
    void whenHealthIndicatorIsSwitchedOff_thenItIsNotThere() {
        guardianApplication()
                .withPropertyValues("management.health.guardian.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("guardianHealthIndicator"));
    }

    private WebApplicationContextRunner guardianApplication() {
        return application()
                .withPropertyValues(
                        "spring.application.name=" + FakeGuardianServer.SERVICE_NAME,
                        "guardian.server-url=" + server.url(),
                        "guardian.credential-id=" + FakeGuardianServer.CREDENTIAL_ID,
                        "guardian.credential-secret=" + FakeGuardianServer.SECRET,
                        "guardian.keys.k1=" + TestApplication.randomKey());
    }

    private static WebApplicationContextRunner application() {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(GuardianAutoConfiguration.class));
    }

    private static boolean isRefreshThreadAlive() {
        return Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread -> thread.getName().equals("guardian-configuration"));
    }

    private static boolean waitForEndOfRefreshThread() {
        for (int i = 0; i < 1000 && isRefreshThreadAlive(); i++) {
            LockSupport.parkNanos(1_000_000);
        }
        return !isRefreshThreadAlive();
    }
}
