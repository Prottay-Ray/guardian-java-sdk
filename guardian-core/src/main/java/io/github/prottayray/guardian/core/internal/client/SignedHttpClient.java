package io.github.prottayray.guardian.core.internal.client;

import io.github.prottayray.guardian.core.internal.client.ConfigurationLoadException.Reason;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class SignedHttpClient {

    private static final String USER_AGENT = "guardian-java-sdk/"
            + Objects.requireNonNullElse(SignedHttpClient.class.getPackage().getImplementationVersion(), "development");

    private static final String GZIP = "gzip";

    private final ServerConnection connection;
    private final RequestSigner signer;
    private final Duration timeout;
    private final Clock clock;
    private final AtomicReference<@Nullable HttpClient> httpClient = new AtomicReference<>();

    SignedHttpClient(ServerConnection connection, Duration timeout, Clock clock) {
        this.connection = connection;
        this.signer = new RequestSigner(connection);
        this.timeout = timeout;
        this.clock = clock;
    }

    ServerAnswer get(String pathAndQuery, @Nullable String etag) throws ConfigurationLoadException {
        HttpRequest.Builder request = signed("GET", pathAndQuery, "");
        if (etag != null) {
            request.header("If-None-Match", "W/\"" + etag + '"');
        }
        return send(request.build());
    }

    ServerAnswer post(String path, String json) throws ConfigurationLoadException {
        return send(signed("POST", path, json)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build());
    }

    private HttpRequest.Builder signed(String method, String pathAndQuery, String body) {
        URI uri = URI.create(connection.serverUrl() + pathAndQuery);
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .header("Accept", "application/json, application/problem+json")
                .header("Accept-Encoding", GZIP)
                .header("User-Agent", USER_AGENT);
        signer.headers(method, uri, body, clock.millis(), UUID.randomUUID().toString())
                .forEach(request::header);
        return request;
    }

    /*
     * Java 17 cannot close the client. Its threads end when nothing refers to it anymore, even if something still holds
     * the application that stopped.
     */
    void disconnect() {
        httpClient.set(null);
    }

    // Only one thread loads.
    private HttpClient client() {
        HttpClient known = httpClient.get();
        if (known != null) {
            return known;
        }
        // A redirect is not followed, because the signature is only for the configured address.
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        httpClient.set(client);
        return client;
    }

    private ServerAnswer send(HttpRequest request) throws ConfigurationLoadException {
        // The timeout of HttpRequest ends with the headers. This one also covers a body that stops halfway.
        CompletableFuture<HttpResponse<byte[]>> response = client().sendAsync(request, info -> new LimitedBody());
        try {
            return unpack(response.get(timeout.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException exception) {
            throw new ConfigurationLoadException(
                    Reason.TIMEOUT,
                    connection.serverUrl() + " did not answer completely within " + timeout.toMillis() + " ms",
                    exception);
        } catch (ExecutionException exception) {
            throw new ConfigurationLoadException(
                    Reason.UNREACHABLE,
                    "The connection to " + connection.serverUrl() + " failed: " + describe(causeOf(exception)),
                    exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ConfigurationLoadException(Reason.UNREACHABLE, "The application is stopping", exception);
        } finally {
            response.cancel(true);
        }
    }

    private static ServerAnswer unpack(HttpResponse<byte[]> response) throws ConfigurationLoadException {
        boolean isPacked = response.headers()
                .firstValue("Content-Encoding")
                .filter(GZIP::equalsIgnoreCase)
                .isPresent();
        try {
            // An answer without a body, such as 304, can have the header too.
            byte[] body =
                    isPacked && response.body().length > 0 ? LimitedBody.unpack(response.body()) : response.body();
            return new ServerAnswer(response.uri(), response.statusCode(), response.headers(), body);
        } catch (IOException exception) {
            throw new ConfigurationLoadException(
                    Reason.INVALID_ANSWER, "The answer cannot be unpacked: " + exception.getMessage(), exception);
        }
    }

    private static Throwable causeOf(ExecutionException exception) {
        Throwable cause = exception.getCause();
        return cause == null ? exception : cause;
    }

    // The JDK often gives the useful information only as the type of the innermost cause.
    private static String describe(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof UnresolvedAddressException) {
            return "the host name is unknown";
        }
        if (failure instanceof ConnectException && cause instanceof ClosedChannelException) {
            return "nothing accepts connections there";
        }
        String name = cause.getClass().getSimpleName();
        return cause.getMessage() == null ? name : name + ", " + cause.getMessage();
    }
}
