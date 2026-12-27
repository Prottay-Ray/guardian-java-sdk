package io.github.prottayray.guardian.spring.internal;

import io.github.prottayray.guardian.core.internal.json.JsonWriter;
import io.github.prottayray.guardian.spring.BlockedReason;
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Answers a blocked request with a problem document, like guardian-server. */
public final class ProblemResponse implements BlockedRequestHandler {

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, BlockedReason reason)
            throws IOException {
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "about:blank");
        problem.put("title", HttpStatus.valueOf(reason.status()).getReasonPhrase());
        problem.put("status", (long) reason.status());
        problem.put("detail", detailOf(reason));
        problem.put("code", reason.name());
        byte[] body = JsonWriter.write(problem);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setContentLength(body.length);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.getOutputStream().write(body);
    }

    private static String detailOf(BlockedReason reason) {
        return switch (reason) {
            case FLOW_VIOLATION -> "This step is not possible now.";
            case FLOW_RUN_NOT_FOUND ->
                "This step has no beginning, took too long, or is already done. Check that before you start again.";
            case FLOW_RUN_OUTDATED -> "This step may already be done. Check whether it is, before you start again.";
            case FLOW_RUN_BUSY -> "Another step is still in progress.";
            case FLOW_BODY_TOO_LARGE -> "The request is too large.";
            case FLOW_UNAVAILABLE -> "This step cannot be checked at the moment. Try again later.";
        };
    }
}
