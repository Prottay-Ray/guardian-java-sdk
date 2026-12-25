package io.github.prottayray.guardian.spring;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Writes the response to a request that Guardian blocked. Declare a bean of this type to replace the default, which
 * is a problem document (RFC 9457) with the reason as its {@code code}.
 */
@FunctionalInterface
public interface BlockedRequestHandler {

    /**
     * Writes the response. The status of the reason is already set, and can be changed.
     *
     * <p>Do not tell the client more than the reason. Details are in the log.
     */
    void handle(HttpServletRequest request, HttpServletResponse response, BlockedReason reason)
            throws IOException, ServletException;
}
