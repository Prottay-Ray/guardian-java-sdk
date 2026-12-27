package io.github.prottayray.guardian.spring;

import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.fixture.FakeGuardianServer;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** An application with the starter, and a guardian-server that delivers some flows to it. */
public final class TestApplication implements AutoCloseable {

    /** Lets the application use Spring Security. */
    public static final String WITH_SPRING_SECURITY = "spring.autoconfigure.exclude=";

    /**
     * What applications exclude that do not use Spring Security, although the tests have it. Both versions of Spring Boot
     * have their own.
     */
    public static final String SECURITY = Stream.of(
                    "org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration",
                    "org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration",
                    "org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration",
                    "org.springframework.boot.actuate.autoconfigure.security.servlet"
                            + ".ManagementWebSecurityAutoConfiguration",
                    "org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration",
                    "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
                    "org.springframework.boot.security.autoconfigure.actuate.web.servlet"
                            + ".ManagementWebSecurityAutoConfiguration",
                    "org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration",
                    "org.springframework.boot.security.autoconfigure.web.servlet"
                            + ".ServletWebSecurityAutoConfiguration")
            .collect(Collectors.joining(","));

    private static final int KEY_BYTES = 32;

    private final FakeGuardianServer server;
    private final ConfigurableApplicationContext context;

    private TestApplication(FakeGuardianServer server, ConfigurableApplicationContext context) {
        this.server = server;
        this.context = context;
    }

    /** Starts an application with these flows. */
    public static TestApplication start(List<SampleFlow> flows, String... properties) {
        return start(flows, Application.class, properties);
    }

    /** Starts an application with these flows and more beans. */
    public static TestApplication start(List<SampleFlow> flows, Class<?> configuration, String... properties) {
        return run(flows, List.of(Application.class, configuration), properties);
    }

    /** Starts an application that has its connection to Redis before it loads the flows. */
    public static TestApplication startWithRedis(List<SampleFlow> flows, String... properties) {
        return startWithRedis(flows, Application.class, properties);
    }

    /** Starts an application with more beans that has its connection to Redis before it loads the flows. */
    public static TestApplication startWithRedis(List<SampleFlow> flows, Class<?> configuration, String... properties) {
        return run(flows, List.of(Application.class, configuration, WaitingForRedis.class), properties);
    }

    private static TestApplication run(List<SampleFlow> flows, List<Class<?>> configurations, String... properties) {
        try {
            FakeGuardianServer server = FakeGuardianServer.start();
            server.publish(flows.toArray(SampleFlow[]::new));
            // Later ones replace earlier ones with the same name.
            Map<String, String> arguments = new LinkedHashMap<>();
            Stream.of(
                            Stream.of(
                                    // On all addresses, the port could also belong to a server on only this one.
                                    "server.address=127.0.0.1",
                                    "server.port=0",
                                    WITH_SPRING_SECURITY + SECURITY,
                                    "spring.application.name=" + FakeGuardianServer.SERVICE_NAME,
                                    "guardian.server-url=" + server.url(),
                                    "guardian.credential-id=" + FakeGuardianServer.CREDENTIAL_ID,
                                    "guardian.credential-secret=" + FakeGuardianServer.SECRET,
                                    "guardian.keys.k1=" + randomKey()),
                            Stream.of(properties))
                    .flatMap(all -> all)
                    .forEach(property -> arguments.put(property.split("=", 2)[0], "--" + property));
            return new TestApplication(
                    server,
                    SpringApplication.run(
                            configurations.toArray(Class<?>[]::new),
                            arguments.values().toArray(String[]::new)));
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** A key as a user creates it. */
    public static String randomKey() {
        byte[] key = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    /** Another user of the application. */
    public Browser newBrowser() {
        return new Browser("http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port"));
    }

    /** A bean of the application. */
    public <T> T bean(String name, Class<T> type) {
        return context.getBean(name, type);
    }

    /** Replaces the flows on guardian-server. The application uses them after its next refresh. */
    public void publish(List<SampleFlow> flows) {
        server.publish(flows.toArray(SampleFlow[]::new));
    }

    /** What the application reported about itself. */
    public List<String> reports() {
        return server.reports();
    }

    /** Stops guardian-server, but not the application. */
    public void stopServer() {
        server.close();
    }

    @Override
    public void close() {
        context.close();
        server.close();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import(TestController.class)
    static class Application {}

    @Configuration(proxyBeanMethods = false)
    static class WaitingForRedis implements BeanPostProcessor {

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            return bean instanceof RedisStores stores ? RedisServer.awaitConnection(stores) : bean;
        }
    }
}
