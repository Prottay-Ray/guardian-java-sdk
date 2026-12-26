package io.github.prottayray.guardian.spring.internal.handlers;

import io.github.prottayray.guardian.core.internal.expression.HandledRequests;
import io.github.prottayray.guardian.core.internal.state.Handlers;
import jakarta.servlet.FilterRegistration;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Finds what the application answers: the handlers of Spring MVC, and other servlets and filters with paths of their
 * own. It only looks at what exists already and never creates a bean.
 *
 * <p>Whenever something can answer requests in a way that nobody can see from outside, it finds nothing at all.
 */
public final class HandlerSearch implements Handlers, ApplicationListener<ApplicationReadyEvent> {

    private static final String DISPATCHER = "org.springframework.web.servlet.DispatcherServlet";
    private static final String EVERYTHING = "/*";
    /** They answer requests in a filter for all paths, or send them to another path. */
    private static final List<String> FRAMEWORKS_IN_FILTERS =
            List.of("org.glassfish.jersey.", "org.apache.wicket.", "org.apache.struts2.", "org.tuckey.web.filters.");
    // Those of Spring and of Spring Boot. A handler then sees another method than Guardian.
    private static final String METHOD_CHANGER = "HiddenHttpMethodFilter";

    private final ConfigurableListableBeanFactory beans;
    private final ServletContext servletContext;
    private volatile boolean isReady;

    public HandlerSearch(ConfigurableListableBeanFactory beans, ServletContext servletContext) {
        this.beans = beans;
        this.servletContext = servletContext;
    }

    /** Before this moment, handlers can be missing. */
    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        isReady = true;
    }

    @Override
    public Optional<List<HandledRequests>> find() {
        if (!isReady) {
            return Optional.empty();
        }
        List<HandledRequests> found = new ArrayList<>();
        List<String> pathsOfSpring = new ArrayList<>();
        for (ServletRegistration servlet :
                servletContext.getServletRegistrations().values()) {
            if (DISPATCHER.equals(servlet.getClassName())) {
                pathsOfSpring.addAll(servlet.getMappings());
            } else if (!add(servlet.getMappings(), found)) {
                return Optional.empty();
            }
        }
        // With several of them, nobody can say which one has which handlers.
        if (pathsOfSpring.size() != 1 || !addFilters(found) || !addSpring(pathsOfSpring.get(0), found)) {
            return Optional.empty();
        }
        return Optional.of(found);
    }

    /** Returns false when a servlet answers all paths. */
    private static boolean add(Collection<String> paths, List<HandledRequests> found) {
        for (String path : paths) {
            if ("/".equals(path) || EVERYTHING.equals(path)) {
                return false;
            }
            found.add(toHandled(path));
        }
        return true;
    }

    /** A filter for all paths mostly lets requests through. One with a path of its own can be there to answer them. */
    private boolean addFilters(List<HandledRequests> found) {
        for (FilterRegistration filter : servletContext.getFilterRegistrations().values()) {
            String type = String.valueOf(filter.getClassName());
            if (type.endsWith(METHOD_CHANGER) || FRAMEWORKS_IN_FILTERS.stream().anyMatch(type::startsWith)) {
                return false;
            }
            filter.getUrlPatternMappings().stream()
                    .filter(path -> !EVERYTHING.equals(path))
                    .map(HandlerSearch::toHandled)
                    .forEach(found::add);
        }
        return true;
    }

    private boolean addSpring(String servletPath, List<HandledRequests> found) {
        List<HandledRequests> handled = new ArrayList<>();
        for (String name :
                BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beans, HandlerMapping.class, true, false)) {
            Object bean = beans.getSingleton(name);
            // Missing for one that is created later, or that belongs to a parent.
            if (bean == null || bean instanceof HandlerMapping mapping && !MappedHandlers.add(mapping, handled)) {
                return false;
            }
        }
        found.addAll(handled);
        List<String> prefix = toHandled(servletPath).segments();
        if (!prefix.isEmpty()) {
            handled.forEach(requests -> found.add(requests.below(prefix)));
        }
        return true;
    }

    /** The paths of servlets have a star only at the end, for any number of parts. */
    private static HandledRequests toHandled(String path) {
        boolean isOpen = path.endsWith(EVERYTHING) || path.startsWith("*") || "/".equals(path);
        String fixed = path.startsWith("*") ? "/" : path.replace("*", "");
        return new HandledRequests(Set.of(), HandledRequests.split(fixed), isOpen);
    }
}
