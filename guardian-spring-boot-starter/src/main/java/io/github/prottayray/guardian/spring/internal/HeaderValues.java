package io.github.prottayray.guardian.spring.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

final class HeaderValues {

    private static final int SEPARATORS = ": \r\n".length();
    private static final int REQUEST_LINE_EXTRAS = "  HTTP/1.1\r\n".length();

    private HeaderValues() {}

    // Names are in lower case, and repeated headers are joined.
    static Map<String, String> toMap(Collection<String> names, Function<String, Collection<String>> values) {
        Map<String, String> headers = new HashMap<>();
        names.forEach(name -> headers.put(name.toLowerCase(Locale.ROOT), String.join(", ", values.apply(name))));
        return headers;
    }

    // How much of its limit for headers a web server needs for this request.
    static long sizeOf(HttpServletRequest request) {
        String query = request.getQueryString();
        long size = REQUEST_LINE_EXTRAS
                + request.getMethod().length()
                + request.getRequestURI().length()
                + (query == null ? 0 : query.length() + 1);
        for (String name : Collections.list(request.getHeaderNames())) {
            for (String value : Collections.list(request.getHeaders(name))) {
                size += name.length() + value.length() + SEPARATORS;
            }
        }
        return size;
    }
}
