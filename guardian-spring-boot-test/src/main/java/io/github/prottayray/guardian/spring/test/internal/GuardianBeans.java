package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.RefreshSettings;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.util.StringUtils;

/**
 * Replaces two beans of the starter, the one that loads flows and the one that connects to Redis, and adds what tests
 * use. All other beans are the real ones.
 */
final class GuardianBeans implements BeanFactoryPostProcessor {

    /** The time for everything in the test module. Only the tests of the SDK replace it. */
    static final String TIME = "guardianTestTime";

    private static final String REFRESHER = "guardianConfigurationRefresher";
    private static final String STORES = "guardianRunStores";
    // The filter of Guardian has the order -50.
    private static final int BEFORE_GUARDIAN = -51;
    private static final Duration REFRESH_INTERVAL = Duration.ofSeconds(30);

    private final List<String> files;
    private final ConfigurableApplicationContext context;
    private final KeyRing redisKeys;

    GuardianBeans(List<String> files, ConfigurableApplicationContext context, KeyRing redisKeys) {
        this.files = files;
        this.context = context;
        this.redisKeys = redisKeys;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beans) {
        if (!beans.containsBeanDefinition(REFRESHER)) {
            requireNoFlows();
            return;
        }
        BeanDefinitionRegistry registry = (BeanDefinitionRegistry) beans;
        registry.removeBeanDefinition(REFRESHER);
        registry.removeBeanDefinition(STORES);
        add(registry, TIME, InstantSource.class, InstantSource::system);
        // Otherwise an application with such a bean of its own would have two to choose from.
        registry.getBeanDefinition(TIME).setAutowireCandidate(false);
        add(registry, "guardianFlowFiles", FlowFiles.class, this::flowFiles);
        add(registry, REFRESHER, ConfigurationRefresher.class, () -> refresher(beans.getBean(FlowFiles.class)));
        add(registry, "guardianMemoryRedis", MemoryRedis.class, () -> new MemoryRedis(time(beans)));
        add(
                registry,
                STORES,
                RedisStores.class,
                () -> RedisStores.in(beans.getBean(MemoryRedis.class), redisKeys, beans.getBean(LimitedLog.class)));
        add(registry, "guardianRefusalMemory", RefusalMemory.class, RefusalMemory::new);
        add(registry, "guardianTester", Users.class, () -> users(beans));
        add(registry, "guardianTestUserFilter", FilterRegistrationBean.class, () -> filter(beans));
        add(registry, "guardianFlowFileReport", FlowFileReport.class, () -> new FlowFileReport(beans));
    }

    private void requireNoFlows() {
        if (!files.isEmpty()) {
            throw new IllegalStateException("@GuardianFlows has no effect, because this application context has no"
                    + " Guardian. It has to be the one of a Servlet application, for example with @SpringBootTest and its"
                    + " default webEnvironment, and guardian.enabled must not be false");
        }
    }

    private static <T> void add(BeanDefinitionRegistry registry, String name, Class<T> type, Supplier<T> supplier) {
        RootBeanDefinition definition = new RootBeanDefinition(type, supplier);
        definition.setDestroyMethodName(AbstractBeanDefinition.INFER_METHOD);
        registry.registerBeanDefinition(name, definition);
    }

    private FlowFiles flowFiles() {
        Environment environment = context.getEnvironment();
        String name = environment.getProperty("guardian.service-name");
        return new FlowFiles(
                files,
                // The one of a web application would look for files outside of the classpath.
                new DefaultResourceLoader(context.getClassLoader()),
                StringUtils.hasText(name) ? name : environment.getRequiredProperty("spring.application.name"));
    }

    private static ConfigurationRefresher refresher(FlowFiles flowFiles) {
        return new ConfigurationRefresher(
                flowFiles,
                List.of(),
                // A test checks what the flow says, also when the application only monitors it at the moment.
                new RefreshSettings(REFRESH_INTERVAL, Duration.ZERO, true, true, Set.of()),
                Clock.systemUTC());
    }

    private static InstantSource time(ConfigurableListableBeanFactory beans) {
        return beans.getBean(TIME, InstantSource.class);
    }

    private Users users(ConfigurableListableBeanFactory beans) {
        InstantSource time = time(beans);
        StorageSettings storage = beans.getBean(StorageSettings.class);
        UserFlows flows = new UserFlows(beans.getBean(ConfigurationRefresher.class));
        return new Users(
                flows,
                new UserRuns(flows, storage, beans.getBean(LimitedLog.class), time),
                new OlderRuns(beans.getBean(MemoryRedis.class), storage.keyRing(), redisKeys),
                time);
    }

    private static FilterRegistrationBean<UserFilter> filter(ConfigurableListableBeanFactory beans) {
        FilterRegistrationBean<UserFilter> registration = new FilterRegistrationBean<>(
                new UserFilter(beans.getBean(Users.class), beans.getBean(RefusalMemory.class)));
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC);
        registration.setOrder(BEFORE_GUARDIAN);
        return registration;
    }
}
