package io.github.prottayray.guardian.spring.internal.handlers;

import io.github.prottayray.guardian.core.internal.expression.HandledRequests;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.function.support.RouterFunctionMapping;
import org.springframework.web.servlet.handler.AbstractUrlHandlerMapping;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

/** Reads which requests a handler mapping of Spring MVC knows. */
final class MappedHandlers {

    private static final String SPRING = "org.springframework.";

    private MappedHandlers() {}

    /** Returns false when the mapping can have handlers that nobody can see from outside. */
    static boolean add(HandlerMapping mapping, List<HandledRequests> found) {
        // One of the application can look for handlers in its own way.
        if (!mapping.getClass().getName().startsWith(SPRING)) {
            return false;
        }
        if (mapping instanceof RequestMappingInfoHandlerMapping methods) {
            methods.getHandlerMethods().keySet().forEach(info -> add(info, found));
            return methods.getDefaultHandler() == null;
        }
        if (mapping instanceof AbstractUrlHandlerMapping paths) {
            paths.getHandlerMap().forEach((path, handler) -> found.add(HandledRequests.of(path, methodsOf(handler))));
            if (paths.getRootHandler() != null) {
                found.add(HandledRequests.of("/", Set.of()));
            }
            return paths.getDefaultHandler() == null;
        }
        // What a function answers can depend on anything.
        return mapping instanceof RouterFunctionMapping functions && functions.getRouterFunction() == null;
    }

    private static void add(RequestMappingInfo info, List<HandledRequests> found) {
        Set<String> methods =
                info.getMethodsCondition().getMethods().stream().map(Enum::name).collect(Collectors.toSet());
        info.getPatternValues().forEach(pattern -> found.add(HandledRequests.of(pattern, methods)));
    }

    /** Files are only answered for GET. Without this, a handler for all files would seem to fit every request. */
    private static Set<String> methodsOf(@Nullable Object handler) {
        if (handler instanceof ResourceHttpRequestHandler files && files.getSupportedMethods() != null) {
            return Set.of(files.getSupportedMethods());
        }
        return Set.of();
    }
}
