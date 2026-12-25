package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.expression.LazyValues;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException;
import io.github.prottayray.guardian.core.internal.expression.UnreadableValueException.Problem;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Shows responses to expressions. */
final class ResponseValues {

    private ResponseValues() {}

    /**
     * Shows a response.
     *
     * @param isComplete false when the body is too large to be read
     */
    static Map<String, Object> of(HeldResponse response, boolean isComplete) {
        return new LazyValues(Map.of(
                "statusCode", () -> (long) response.getStatus(),
                "headers", () -> headers(response),
                "body", () -> body(response, isComplete)));
    }

    private static Map<String, String> headers(HeldResponse response) {
        Map<String, String> headers = HeaderValues.toMap(response.getHeaderNames(), response::getHeaders);
        // Tomcat keeps the content type apart from the other headers until the response is sent.
        if (response.getContentType() != null) {
            headers.put("content-type", response.getContentType());
        }
        response.redirectLocation().ifPresent(location -> headers.put("location", location));
        return headers;
    }

    private static @Nullable Object body(HeldResponse response, boolean isComplete) {
        if (!isComplete) {
            throw new UnreadableValueException(Problem.TOO_LARGE);
        }
        return JsonBody.read(response.body(), response.getContentType());
    }
}
