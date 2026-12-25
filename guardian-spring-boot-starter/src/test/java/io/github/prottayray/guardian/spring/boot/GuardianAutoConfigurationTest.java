package io.github.prottayray.guardian.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.TestApplication;
import java.io.IOException;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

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
    void whenGuardianIsSwitchedOff_thenNoOtherPropertyIsNeeded() {
        application()
                .withPropertyValues("guardian.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ConfigurationRefresher.class));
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
