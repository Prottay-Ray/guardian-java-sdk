package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.NamedStage;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.github.prottayray.guardian.core.internal.run.Rule;
import io.github.prottayray.guardian.core.internal.run.StageExecution;
import io.github.prottayray.guardian.spring.FlowContext;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * An application with the flows of all examples, of which only one is there at a time. Everything else is as in the test
 * of an application, except for what the constructor gets.
 */
final class ExampleApplication implements AutoCloseable, DecisionListener {

    /** The outcome of the last request, in the words of the file. */
    final Map<String, Object> outcome = new LinkedHashMap<>();
    /** What the application puts into the context. */
    Map<String, Object> stores = Map.of();
    /** What the application answers. */
    Map<String, Object> response = Map.of();
    /** The flow that is there now. */
    long flowId;

    private final InstantSource time;
    private final ConfigurableApplicationContext context;

    /**
     * Starts the application.
     *
     * @param redis null for the one in memory
     */
    ExampleApplication(List<String> files, String service, InstantSource time, @Nullable RealRedis redis) {
        this.time = time;
        SpringApplication application = new SpringApplication(Nothing.class);
        application.addInitializers(starting -> {
            new GuardianCustomizer(files).customizeContext(starting, null);
            starting.getBeanFactory().addBeanPostProcessor(new Replacements(starting.getBeanFactory(), redis));
            starting.getBeanFactory().registerSingleton("exampleHandler", handler(starting));
        });
        context = application.run(
                "--server.port=0", "--server.address=127.0.0.1", "--spring.application.name=" + service);
    }

    Users users() {
        return context.getBean(Users.class);
    }

    Instant now() {
        return time.instant();
    }

    String url() {
        return "http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port");
    }

    private FilterRegistrationBean<Filter> handler(ConfigurableApplicationContext starting) {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, answer, chain) -> {
            stores.forEach(starting.getBean(FlowContext.class)::put);
            HttpServletResponse http = (HttpServletResponse) answer;
            http.setStatus(((Long) response.get("status")).intValue());
            ExampleFlows.list(response.get("headers"))
                    .forEach(header -> http.setHeader((String) header.get("name"), (String) header.get("value")));
            http.getWriter().write((String) response.get("body"));
        });
        registration.setOrder(0);
        return registration;
    }

    @Override
    public void refused(FlowResult result) {
        hear("BLOCKED", result.stage(), result.problem().rule());
    }

    @Override
    public void handled(Flow flow, StageExecution execution, @Nullable Rule failed) {
        hear(failed == null ? "DONE" : "NOT_DONE", execution.stage(), failed);
    }

    private void hear(String what, @Nullable NamedStage stage, @Nullable Rule rule) {
        outcome.put("outcome", what);
        outcome.put("stageKey", stage == null ? null : stage.name());
        outcome.put("rule", rule == null ? null : rule.name());
    }

    @Override
    public void close() {
        context.close();
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Nothing {}

    /** Shows only one flow, and uses the clock and the Redis of the test. */
    private final class Replacements implements BeanPostProcessor {

        private final BeanFactory beans;
        private final @Nullable RealRedis redis;

        Replacements(BeanFactory beans, @Nullable RealRedis redis) {
            this.beans = beans;
            this.redis = redis;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            if (GuardianBeans.TIME.equals(name)) {
                return time;
            }
            if (bean instanceof FlowGuard) {
                return new FlowGuard(
                        new OneFlow(beans.getBean(ConfigurationRefresher.class)),
                        beans.getBean(StorageSettings.class),
                        time.withZone(ZoneOffset.UTC),
                        ExampleApplication.this,
                        beans.getBean(LimitedLog.class));
            }
            if (redis != null && bean instanceof RedisStores) {
                return redis.stores();
            }
            return redis != null && bean instanceof Users ? usersOf(redis) : bean;
        }

        private Users usersOf(RealRedis real) {
            UserFlows flows = new UserFlows(beans.getBean(ConfigurationRefresher.class));
            StorageSettings storage = beans.getBean(StorageSettings.class);
            return new Users(
                    flows,
                    new UserRuns(flows, storage, beans.getBean(LimitedLog.class), time),
                    new OlderRuns(real, storage.keyRing(), real.keys()),
                    time);
        }
    }

    private final class OneFlow implements ConfigurationSource {

        private final ConfigurationSource all;

        OneFlow(ConfigurationSource all) {
            this.all = all;
        }

        @Override
        public Optional<Configuration> current() {
            return all.current()
                    .map(configuration -> new Configuration(
                            configuration.snapshotId(),
                            configuration.environment(),
                            null,
                            configuration.flow(flowId).stream().toList(),
                            List.of(),
                            List.of()));
        }

        @Override
        public Instant askedAt() {
            return Instant.MAX;
        }

        @Override
        public void versionStartedElsewhere(String snapshotId) {
            throw new AssertionError("No version waits");
        }

        @Override
        public void refreshSoon() {
            throw new AssertionError("Everything is loaded");
        }
    }
}
