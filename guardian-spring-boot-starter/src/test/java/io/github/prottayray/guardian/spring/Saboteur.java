package io.github.prottayray.guardian.spring;

import io.github.prottayray.guardian.core.internal.configuration.Configuration;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationRefresher;
import io.github.prottayray.guardian.core.internal.configuration.ConfigurationSource;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.request.DecisionListener;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.StorageSettings;
import io.github.prottayray.guardian.core.internal.run.FlowResult;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.distribution.pause.PauseDetector;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Enumeration;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

// Makes one step of Guardian fail, without a switch in Guardian itself.
final class Saboteur {

    enum Step {
        // Nobody knows yet whether the request belongs to a flow.
        CONFIGURATION(false),
        CLOCK(false),
        // The client chooses these, so only a flow that the request belongs to may read them.
        COOKIES(true),
        HEADERS(true),
        // The request is a stage, and its run has to move on afterwards.
        THREAD(true),
        EXCHANGE(true),
        // Nothing that the decision depends on.
        ARRIVAL(false),
        LISTENER(false),
        TIMER(false),
        // After the handler.
        STATUS(false),
        SET_COOKIE(false),
        CLOCK_AFTERWARDS(false);

        final boolean isBlockedWhenEnforced;

        Step(boolean isBlockedWhenEnforced) {
            this.isBlockedWhenEnforced = isBlockedWhenEnforced;
        }
    }

    enum Kind {
        EXCEPTION,
        LINKAGE,
        STACK_OVERFLOW
    }

    static final AtomicInteger HANDLED = new AtomicInteger();

    private static volatile Step broken;
    private static volatile Kind kind = Kind.EXCEPTION;
    private static volatile Throwable passedOn;
    private static volatile boolean isFirst;

    private Saboteur() {}

    static void breakStep(Step step, Kind how) {
        HANDLED.set(0);
        passedOn = null;
        isFirst = true;
        kind = how;
        broken = step;
    }

    static void repair() {
        broken = null;
    }

    // What the filters before Guardian got from it.
    static Throwable passedOn() {
        return passedOn;
    }

    private static void at(Step step) {
        if (broken == step) {
            switch (kind) {
                case EXCEPTION -> throw new IllegalStateException("This is a defect");
                case LINKAGE -> throw new NoSuchMethodError("This is a defect");
                default -> throw new StackOverflowError("This is a defect");
            }
        }
    }

    // For what works again when an asynchronous request comes back.
    private static void onceAt(Step step) {
        if (broken == step && isFirst) {
            isFirst = false;
            at(step);
        }
    }

    static class Beans {

        @Bean
        FilterRegistrationBean<Filter> sabotage() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(Saboteur::filter);
            // Before the first filter of Guardian, because the application registers this one earlier.
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            registration.setAsyncSupported(true);
            return registration;
        }

        @Bean
        DecisionListener brokenListener() {
            return new BrokenListener();
        }

        @Bean
        SimpleMeterRegistry brokenRegistry() {
            return new BrokenRegistry();
        }

        @Bean
        static BeanPostProcessor brokenGuard(BeanFactory beans) {
            return new BrokenGuard(beans);
        }
    }

    private static void filter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        try {
            chain.doFilter(new BrokenRequest((HttpServletRequest) request), new BrokenResponse((HttpServletResponse)
                    response));
        } catch (ServletException exception) {
            passedOn = exception.getRootCause();
            throw exception;
        }
    }

    private static final class BrokenRequest extends HttpServletRequestWrapper {

        BrokenRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public Cookie[] getCookies() {
            at(Step.COOKIES);
            return super.getCookies();
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            // For the size. The application asks too, and only Guardian may fail.
            if (broken == Step.HEADERS && isAskedBy("sizeOf")) {
                at(Step.HEADERS);
            }
            return super.getHeaderNames();
        }

        @Override
        public void setAttribute(String name, Object value) {
            if (name.endsWith(".RequestThread")) {
                at(Step.ARRIVAL);
            }
            if (name.endsWith(".exchange")) {
                at(Step.EXCHANGE);
            }
            super.setAttribute(name, value);
        }

        @Override
        public Object getAttribute(String name) {
            if (name.endsWith(".RequestThread") && super.getAttribute(name) != null) {
                at(Step.THREAD);
            }
            return super.getAttribute(name);
        }
    }

    private static final class BrokenResponse extends HttpServletResponseWrapper {

        BrokenResponse(HttpServletResponse response) {
            super(response);
        }

        @Override
        public int getStatus() {
            // The application asks too, and only Guardian may fail.
            if (broken == Step.STATUS && isAskedBy("moveRuns")) {
                at(Step.STATUS);
            }
            return super.getStatus();
        }

        @Override
        public void addHeader(String name, String value) {
            if ("Set-Cookie".equalsIgnoreCase(name)) {
                at(Step.SET_COOKIE);
            }
            super.addHeader(name, value);
        }
    }

    private static boolean isAskedBy(String method) {
        return StackWalker.getInstance()
                .walk(frames -> frames.anyMatch(frame -> frame.getMethodName().contains(method)));
    }

    private static final class BrokenListener implements DecisionListener {

        @Override
        public void allowed(FlowResult result) {
            at(Step.LISTENER);
        }
    }

    private static final class BrokenRegistry extends SimpleMeterRegistry {

        @Override
        protected Timer newTimer(Meter.Id id, DistributionStatisticConfig config, PauseDetector detector) {
            Timer timer = super.newTimer(id, config, detector);
            return id.getName().startsWith("guardian") ? new BrokenTimer(timer) : timer;
        }
    }

    private record BrokenTimer(Timer timer) implements Timer {

        @Override
        public void record(long amount, TimeUnit unit) {
            at(Step.TIMER);
            timer.record(amount, unit);
        }

        @Override
        public <T> T record(Supplier<T> work) {
            return timer.record(work);
        }

        @Override
        public <T> T recordCallable(Callable<T> work) throws Exception {
            return timer.recordCallable(work);
        }

        @Override
        public void record(Runnable work) {
            timer.record(work);
        }

        @Override
        public long count() {
            return timer.count();
        }

        @Override
        public double totalTime(TimeUnit unit) {
            return timer.totalTime(unit);
        }

        @Override
        public double max(TimeUnit unit) {
            return timer.max(unit);
        }

        @Override
        public TimeUnit baseTimeUnit() {
            return timer.baseTimeUnit();
        }

        @Override
        public HistogramSnapshot takeSnapshot() {
            return timer.takeSnapshot();
        }

        @Override
        public Id getId() {
            return timer.getId();
        }
    }

    private record BrokenGuard(BeanFactory beans) implements BeanPostProcessor {

        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            return bean instanceof FlowGuard
                    ? new FlowGuard(
                            new BrokenSource(beans.getBean(ConfigurationRefresher.class)),
                            beans.getBean(StorageSettings.class),
                            new BrokenClock(),
                            DecisionListener.all(beans.getBeanProvider(DecisionListener.class)
                                    .orderedStream()
                                    .toList()),
                            beans.getBean(LimitedLog.class))
                    : bean;
        }
    }

    private record BrokenSource(ConfigurationSource source) implements ConfigurationSource {

        @Override
        public Optional<Configuration> current() {
            onceAt(Step.CONFIGURATION);
            return source.current();
        }

        @Override
        public Instant askedAt() {
            return source.askedAt();
        }

        @Override
        public void versionStartedElsewhere(String snapshotId) {
            source.versionStartedElsewhere(snapshotId);
        }

        @Override
        public void refreshSoon() {
            source.refreshSoon();
        }
    }

    private static final class BrokenClock extends Clock {

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            at(HANDLED.get() == 0 ? Step.CLOCK : Step.CLOCK_AFTERWARDS);
            return Instant.now();
        }
    }
}
