package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import io.github.prottayray.guardian.core.internal.json.JsonException;
import io.github.prottayray.guardian.core.internal.json.JsonObject;
import io.github.prottayray.guardian.core.internal.json.JsonType;
import java.net.HttpURLConnection;
import java.net.http.HttpResponse;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/** Explains an answer that is not a configuration. */
final class ErrorAnswer {

    private static final String POSSIBLE_REASONS = "It does not say why. Check guardian.service-name,"
            + " guardian.credential-id and guardian.credential-secret, and that the clock of this computer is right."
            + " Check in the console that the credential was not revoked or replaced, that the service and the"
            + " environment are active, and that the allowed networks of the service include this application";
    private static final int TOO_MANY_REQUESTS = 429;
    private static final long ACCEPTED_MINUTES = 5;
    // The Date header has no fractions, and the answer took some time.
    private static final Duration ACCEPTED_CLOCK_DIFFERENCE =
            Duration.ofMinutes(ACCEPTED_MINUTES).minusSeconds(10);

    private ErrorAnswer() {}

    static ConfigurationLoadException toException(HttpResponse<byte[]> response, Instant receivedAt) {
        int status = response.statusCode();
        String answer = response.uri().getAuthority() + " answered with status " + status
                + code(response).map(code -> " " + code).orElse("");
        if (status == HttpURLConnection.HTTP_UNAUTHORIZED) {
            return new ConfigurationLoadException(Reason.REJECTED, answer + ". " + reasonFor(response, receivedAt));
        }
        if (status >= HttpURLConnection.HTTP_INTERNAL_ERROR || status == TOO_MANY_REQUESTS) {
            return new ConfigurationLoadException(Reason.UNAVAILABLE, answer);
        }
        return new ConfigurationLoadException(Reason.WRONG_ADDRESS, answer);
    }

    static void requireJson(HttpResponse<byte[]> response) throws ConfigurationLoadException {
        String contentType = response.headers().firstValue("Content-Type").orElse("no content type");
        if (!contentType.startsWith("application/json")) {
            throw new ConfigurationLoadException(
                    Reason.WRONG_ADDRESS,
                    response.uri().getAuthority() + " answered with " + contentType + " instead of a configuration");
        }
    }

    private static Optional<String> code(HttpResponse<byte[]> response) {
        try {
            return JsonObject.read(response.body()).optional("code", JsonType.TEXT);
        } catch (JsonException exception) {
            return Optional.empty();
        }
    }

    // The server does not say why it rejected a request, but its clock is in every answer.
    private static String reasonFor(HttpResponse<byte[]> response, Instant receivedAt) {
        return serverTime(response)
                .map(serverTime -> Duration.between(serverTime, receivedAt))
                .filter(difference -> difference.abs().compareTo(ACCEPTED_CLOCK_DIFFERENCE) > 0)
                .map(difference -> "The clock of this computer is "
                        + difference.abs().toMinutes() + " minutes "
                        + (difference.isNegative() ? "behind" : "ahead of") + " the clock of the server, and at most "
                        + ACCEPTED_MINUTES + " are accepted")
                .orElse(POSSIBLE_REASONS);
    }

    private static Optional<Instant> serverTime(HttpResponse<byte[]> response) {
        try {
            return response.headers()
                    .firstValue("Date")
                    .map(date -> ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME)
                            .toInstant());
        } catch (DateTimeException exception) {
            return Optional.empty();
        }
    }
}
