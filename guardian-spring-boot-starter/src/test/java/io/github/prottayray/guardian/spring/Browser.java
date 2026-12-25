package io.github.prottayray.guardian.spring;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Sends requests and keeps the cookies, also over plain HTTP. */
public final class Browser {

    private static final String JSON = "application/json";

    private final Map<String, String> cookies = new TreeMap<>();
    private final HttpClient client;
    private final String address;

    Browser(String address) {
        this(address, HttpClient.newHttpClient());
    }

    private Browser(String address, HttpClient client) {
        this.address = address;
        this.client = client;
    }

    /** The same user, who sends another request at the same time. */
    public Browser copy() {
        return copyFor(address);
    }

    /** The same user on another instance, as a load balancer would choose it. */
    public Browser at(Browser other) {
        return copyFor(other.address);
    }

    private Browser copyFor(String otherAddress) {
        Browser copy = new Browser(otherAddress, client);
        copy.cookies.putAll(cookies);
        return copy;
    }

    /** Where the application listens. */
    public String address() {
        return address;
    }

    public Map<String, String> cookies() {
        return cookies;
    }

    /** Returns as soon as the headers arrive, and reads the body afterwards. */
    public HttpResponse<Stream<String>> open(String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(address + path))
                .timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofLines()).join();
    }

    public HttpResponse<String> post(String path) {
        return post(path, "");
    }

    public HttpResponse<String> post(String path, String json) {
        return send("POST", path, JSON, json.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Sends any request.
     *
     * @param headers names and values in turns
     */
    public HttpResponse<String> send(String method, String path, String contentType, byte[] body, String... headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(address + path))
                .timeout(Duration.ofSeconds(20))
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        if (!contentType.isEmpty()) {
            request.header("Content-Type", contentType);
        }
        if (headers.length > 0) {
            request.headers(headers);
        }
        if (!cookies.isEmpty()) {
            request.header(
                    "Cookie",
                    cookies.entrySet().stream().map(Map.Entry::toString).collect(Collectors.joining("; ")));
        }
        try {
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            response.headers().allValues("Set-Cookie").forEach(this::keep);
            return response;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private void keep(String header) {
        String[] cookie = header.split(";", 2)[0].split("=", 2);
        if (header.contains("Max-Age=0")) {
            cookies.remove(cookie[0]);
        } else {
            cookies.put(cookie[0], cookie[1]);
        }
    }
}
