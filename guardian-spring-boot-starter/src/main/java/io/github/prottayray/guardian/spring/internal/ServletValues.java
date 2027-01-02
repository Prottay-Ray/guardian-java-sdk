package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.expression.LazyValues;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException.Problem;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;

// As Spring shows requests to the handler. Decision 6 has the details.
final class ServletValues {

    private static final Logger LOG = LoggerFactory.getLogger(ServletValues.class);

    private ServletValues() {}

    // Reads nothing yet. The client chooses all of it, so a failure has to count for the flow that needs the value.
    static IncomingRequest of(GuardedServletRequest request, String cookiePrefix, Caller caller) {
        Map<String, Object> values = new LazyValues(Map.of(
                "method", () -> method(request),
                "path", () -> path(request),
                "segments", () -> segments(request),
                "headers",
                        () -> HeaderValues.toMap(
                                Collections.list(request.getHeaderNames()),
                                name -> Collections.list(request.getHeaders(name))),
                "query", () -> parameters(request),
                "body", () -> body(request)));
        return new IncomingRequest(
                values,
                RequestCookies.readWhenNeeded(() -> cookies(request, cookiePrefix), () -> HeaderValues.sizeOf(request)),
                caller);
    }

    // Spring answers HEAD with the handler for GET.
    private static String method(HttpServletRequest request) {
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        return HttpMethod.HEAD.name().equals(method) ? HttpMethod.GET.name() : method;
    }

    private static String path(HttpServletRequest request) {
        return "/" + String.join("/", segments(request));
    }

    /*
     * Repeated slashes count as one, as they do for a server that looks for a servlet. A path with . or .. has no
     * value: a server follows them and Spring does not, so nobody knows here which handler comes.
     */
    private static List<String> segments(HttpServletRequest request) {
        List<String> segments = new ArrayList<>();
        for (PathContainer.Element element : RequestPath.parse(request.getRequestURI(), request.getContextPath())
                .pathWithinApplication()
                .elements()) {
            if (element instanceof PathContainer.PathSegment segment) {
                String name = segment.valueToMatch();
                if (".".equals(name) || "..".equals(name)) {
                    throw new UnreadableValueException(Problem.INVALID);
                }
                if (!name.isEmpty()) {
                    // An encoded slash belongs to the segment and does not separate two of them.
                    segments.add(name.replace("/", "%2F"));
                }
            }
        }
        return List.copyOf(segments);
    }

    private static Map<String, String> parameters(GuardedServletRequest request) {
        MediaType type = JsonBody.parse(request.getContentType());
        if (isMultipart(type)) {
            readParts(request);
        }
        Map<String, String> parameters = new LinkedHashMap<>();
        try {
            request.readParameters(isForm(type))
                    .forEach((name, values) -> parameters.put(name, String.join(",", values)));
        } catch (IllegalStateException exception) {
            throw new UnreadableValueException(Problem.INVALID, exception);
        }
        return parameters;
    }

    private static boolean isForm(@Nullable MediaType type) {
        return type != null && MediaType.APPLICATION_FORM_URLENCODED.equalsTypeAndSubtype(type);
    }

    private static boolean isMultipart(@Nullable MediaType type) {
        return type != null && "multipart".equalsIgnoreCase(type.getType());
    }

    // Like Spring does it. The order of repeated parameters in Tomcat depends on what is read first.
    private static void readParts(HttpServletRequest request) {
        try {
            request.getParts();
        } catch (IOException | ServletException | IllegalStateException exception) {
            LOG.debug("The parts of a request cannot be read, so the application cannot read them either", exception);
        }
    }

    private static @Nullable Object body(GuardedServletRequest request) {
        MediaType type = JsonBody.parse(request.getContentType());
        if (isForm(type)) {
            return parameters(request);
        }
        if (isMultipart(type)) {
            // The application reads its parts from the original body.
            throw new UnreadableValueException(Problem.INVALID);
        }
        return JsonBody.read(request.readBody(), request.getContentType());
    }

    private static Map<String, String> cookies(HttpServletRequest request, String prefix) {
        Map<String, String> guardianCookies = new HashMap<>();
        Cookie[] cookies = request.getCookies();
        for (Cookie cookie : cookies == null ? new Cookie[0] : cookies) {
            if (cookie.getName().startsWith(prefix)) {
                guardianCookies.putIfAbsent(cookie.getName(), cookie.getValue());
            }
        }
        return guardianCookies;
    }
}
