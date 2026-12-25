package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.github.prottayray.guardian.fixture.FlowBuilder;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Somebody sends bodies, parameters and headers that a client never sends, to get around a stage or to harm the
 * application. The stages are found by what is in the request, so everything that Guardian cannot read matters.
 */
@ExtendWith(OutputCaptureExtension.class)
class BodyAttackTest {

    private static final String PAID = "PAID";
    private static final String PAY = "{\"action\":\"pay\"}";
    private static final String JSON = "Content-Type: application/json";
    private static final String FORM = "Content-Type: application/x-www-form-urlencoded";
    private static final String MULTIPART = "Content-Type: multipart/form-data; boundary=b";
    private static final int MANY = 12_000;

    // Tomcat stops after some fields, and Guardian does not, because it keeps the body of a form for the handler. A
    // body
    // that ends early gets a 400 from Tomcat as soon as somebody notices, and Guardian reads further than Jackson.
    private static final Set<String> ANSWERED_DIFFERENTLY = Set.of(
            "form with too many fields",
            "form with broken encoding",
            "body ends early",
            "chunks that end early",
            "broken chunk");

    private static final int MUCH = 3_000_000;

    private static TestApplication application;

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(
                List.of(
                        byContent(1, "enforced").build(),
                        byContent(2, "monitored").mode("MONITOR").build()),
                Handlers.class);
    }

    private static FlowBuilder byContent(long id, String path) {
        return flow(id).stage(path + "-start")
                .stage("body", "requestMatcher", "request.path == '/" + path + "-body' && request.body.action == 'pay'")
                .stage(
                        "text",
                        "requestMatcher",
                        "request.path == '/" + path + "-text' && request.body.action.contains('pay')")
                .stage(
                        "query",
                        "requestMatcher",
                        "request.path == '/" + path + "-query' && request.query.action.contains('pay')");
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    static Stream<Arguments> requests() {
        Map<String, byte[]> requests = new LinkedHashMap<>();
        addJson(requests);
        addTypes(requests);
        addLarge(requests);
        addForms(requests);
        addMultipart(requests);
        addHeadersAndChunks(requests);
        return requests.entrySet().stream().map(entry -> Arguments.of(entry.getKey(), entry.getValue()));
    }

    private static void addJson(Map<String, byte[]> requests) {
        requests.put("normal", with(PAY, JSON));
        requests.put("name twice", with("{\"action\":\"look\",\"action\":\"pay\"}", JSON));
        requests.put("name twice, other order", with("{\"action\":\"pay\",\"action\":\"look\"}", JSON));
        requests.put("escaped name", with("{\"\\u0061ction\":\"pay\"}", JSON));
        requests.put("escaped value", with("{\"action\":\"p\\u0061y\"}", JSON));
        requests.put("two values", with("{\"action\":\"look\"}" + PAY, JSON));
        requests.put("text after it", with(PAY + "x", JSON));
        requests.put("comment", with("/*x*/" + PAY, JSON));
        requests.put("single quotes", with("{'action':'pay'}", JSON));
        requests.put("byte order mark", with("\uFEFF" + PAY, JSON));
    }

    private static void addTypes(Map<String, byte[]> requests) {
        requests.put("no type", with(PAY));
        requests.put("other type", with(PAY, "Content-Type: text/plain"));
        requests.put("other JSON type", with(PAY, "Content-Type: application/x+json"));
        requests.put("type in capitals", with(PAY, "Content-Type: APPLICATION/JSON"));
        requests.put("invalid type", with(PAY, "Content-Type: application/json;;;=x"));
        requests.put("two types", with(PAY, "Content-Type: text/plain", JSON));
        requests.put("unknown charset", with(PAY, JSON + ";charset=nothing"));
        requests.put("wrong charset", with(PAY, JSON + ";charset=UTF-16"));
        requests.put("EBCDIC", with(PAY.getBytes(Charset.forName("IBM037")), JSON + ";charset=IBM037"));
        requests.put("UTF-7", with(PAY, JSON + ";charset=UTF-7"));
        requests.put("UTF-16", with(PAY.getBytes(StandardCharsets.UTF_16), JSON));
        requests.put("UTF-32", with(PAY.getBytes(Charset.forName("UTF-32")), JSON));
        requests.put("pretends to be compressed", with(PAY, JSON, "Content-Encoding: gzip"));
    }

    private static void addLarge(Map<String, byte[]> requests) {
        requests.put("deep", with("{\"action\":\"pay\",\"x\":" + "[".repeat(MANY) + "]".repeat(MANY) + "}", JSON));
        requests.put("only brackets", with("[".repeat(200_000), JSON));
        requests.put("long number", with("{\"action\":\"pay\",\"x\":" + "9".repeat(MANY) + "}", JSON));
        requests.put("huge exponent", with("{\"action\":\"pay\",\"x\":1e999999999}", JSON));
        requests.put(
                "many names",
                with(
                        IntStream.range(0, MANY)
                                .mapToObj(i -> "\"n" + i + "\":0")
                                .collect(Collectors.joining(",", "{", ",\"action\":\"pay\"}")),
                        JSON));
        requests.put("larger than the limit", with("{\"action\":\"pay\",\"x\":\"" + "x".repeat(300_000) + "\"}", JSON));
    }

    private static void addForms(Map<String, byte[]> requests) {
        requests.put("form", with("action=pay", FORM));
        requests.put("form twice", with("action=look&action=pay", FORM));
        requests.put("form encoded", with("%61ction=p%61y", FORM));
        requests.put("form with broken encoding", with("x=%zz&action=pay", FORM));
        requests.put("form with too many fields", with("x=1&".repeat(MANY) + "action=pay", FORM));
        requests.put("form that is too large", with("action=pay&x=" + "x".repeat(MUCH), FORM));
        requests.put("query", request("?action=pay", new byte[0]));
        requests.put("query with broken encoding", request("?x=%zz&action=pay", new byte[0]));
        requests.put("query without a name", request("?=x&&action=pay", new byte[0]));
    }

    private static void addMultipart(Map<String, byte[]> requests) {
        requests.put("multipart", with(part("action", "pay"), MULTIPART));
        requests.put("multipart without boundary", with(part("action", "pay"), "Content-Type: multipart/form-data"));
        requests.put("multipart without end", with(part("action", "pay").replace("--b--", ""), MULTIPART));
        requests.put(
                "multipart with many parts",
                with(part("x", "1").replace("--b--\r\n", "").repeat(300) + part("action", "pay"), MULTIPART));
        requests.put(
                "multipart that is mixed", with(part("action", "pay"), "Content-Type: multipart/mixed; boundary=b"));
    }

    private static void addHeadersAndChunks(Map<String, byte[]> requests) {
        requests.put(
                "cookies", with(PAY, JSON, "Cookie: __Host-guardian-1=\"a; __Host-guardian-1=; =;;,", "Cookie: a"));
        requests.put(
                "many cookies",
                with(
                        PAY,
                        JSON,
                        "Cookie: "
                                + IntStream.range(0, 150)
                                        .mapToObj(i -> "__Host-guardian-" + i + "=" + i)
                                        .collect(Collectors.joining("; "))));
        requests.put("body ends early", early(PAY));
        requests.put("body ends early inside", early("{\"action\":\"pa"));
        requests.put("chunks", chunked("5\r\n{\"act\r\nb\r\nion\":\"pay\"}\r\n0\r\n\r\n"));
        requests.put("chunks that end early", chunked("10\r\n" + PAY + "\r\n"));
        requests.put("broken chunk", chunked("10\r\n" + PAY + "\r\nzz\r\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requests")
    void whenRequestIsStrange_thenNoHandlerPaysWithoutTheStageBefore(String name, byte[] request, CapturedOutput output)
            throws IOException {
        for (String handler : List.of("body", "text", "query")) {
            String response = send("/enforced-" + handler, request);

            assertThat(response).as(handler).doesNotContain(PAID).doesNotContain("HTTP/1.1 5");
        }
        assertThat(output).doesNotContain("Checking a request against flow");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requests")
    void whenFlowIsMonitored_thenStrangeRequestGetsTheSameAnswerAsWithoutGuardian(String name, byte[] request)
            throws IOException {
        assumeFalse(ANSWERED_DIFFERENTLY.contains(name));
        for (String handler : List.of("body", "text", "query")) {
            assertThat(withoutDate(send("/monitored-" + handler, request), "monitored"))
                    .as(handler)
                    .isEqualTo(withoutDate(send("/unprotected-" + handler, request), "unprotected"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"monitored", "unprotected"})
    void whenBodyEndsEarly_thenNoHandlerTakesItForComplete(String path) throws IOException {
        for (byte[] request : List.of(early(PAY), chunked("10\r\n" + PAY + "\r\n"))) {
            assertThat(send("/" + path + "-text", request)).doesNotContain(PAID, "nothing");
        }
    }

    /** For example to check the signature of a webhook. */
    @Test
    void whenHandlerReadsTheBytesOfForm_thenTheyAreStillThere() throws IOException {
        String form = "x=1&action=p%61y&y=%C3%BC+";

        assertThat(send("/monitored-text", with(form, FORM))).endsWith("nothing with " + form.length());
    }

    @Test
    void whenNormalRequestIsSent_thenHandlersWouldPay() throws IOException {
        assertThat(send("/unprotected-body", with(PAY, JSON))).contains(PAID);
        assertThat(send("/unprotected-text", with(PAY, JSON))).contains(PAID);
        assertThat(send("/unprotected-query", request("?action=pay", new byte[0])))
                .contains(PAID);
    }

    private static String withoutDate(String response, String path) {
        return response.replaceAll("Date: .*", "")
                .replaceAll("\"timestamp\":\"[^\"]*\"", "")
                .replace(path, "path")
                .replaceAll("\r\n[0-9a-f]+\r\n", "\r\n");
    }

    private static byte[] with(String body, String... headers) {
        return with(body.getBytes(StandardCharsets.UTF_8), headers);
    }

    private static byte[] with(byte[] body, String... headers) {
        return request("", body, headers);
    }

    private static byte[] request(String query, byte[] body, String... headers) {
        return bytes(query, "Content-Length: " + body.length, body, headers);
    }

    private static byte[] early(String body) {
        return bytes("", "Content-Length: 100", body.getBytes(StandardCharsets.UTF_8), JSON);
    }

    private static byte[] chunked(String body) {
        return bytes("", "Transfer-Encoding: chunked", body.getBytes(StandardCharsets.UTF_8), JSON);
    }

    private static byte[] bytes(String query, String length, byte[] body, String... headers) {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        String head = query + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + length + "\r\n"
                + Stream.of(headers).map(header -> header + "\r\n").collect(Collectors.joining())
                + "\r\n";
        request.writeBytes(head.getBytes(StandardCharsets.ISO_8859_1));
        request.writeBytes(body);
        return request.toByteArray();
    }

    private static String part(String name, String value) {
        return "--b\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n--b--\r\n";
    }

    private static String send(String path, byte[] request) throws IOException {
        URI address = URI.create(application.newBrowser().address());
        try (Socket socket = new Socket(address.getHost(), address.getPort())) {
            socket.setSoTimeout(10_000);
            try {
                socket.getOutputStream().write(("POST " + path).getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().write(request);
                socket.shutdownOutput();
            } catch (IOException exception) {
                // The server can answer before it has read everything.
            }
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            try {
                socket.getInputStream().transferTo(response);
            } catch (IOException exception) {
                // It can also close the connection then.
            }
            return response.toString(StandardCharsets.UTF_8);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(PaymentController.class)
    static class Handlers {}

    /** Reads what it needs in every way that Spring has. */
    @RestController
    static class PaymentController {

        @PostMapping({"/enforced-body", "/monitored-body", "/unprotected-body"})
        String readObject(@RequestBody Map<String, Object> body) {
            return answer(String.valueOf(body.get("action")));
        }

        @PostMapping({"/enforced-text", "/monitored-text", "/unprotected-text"})
        String readText(HttpServletRequest request) throws IOException {
            String body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return answer(body) + " with " + body.length();
        }

        @PostMapping({"/enforced-query", "/monitored-query", "/unprotected-query"})
        String readParameter(@RequestParam String action) {
            return answer(action);
        }

        private static String answer(String action) {
            return action.contains("pay") ? PAID : "nothing";
        }
    }
}
