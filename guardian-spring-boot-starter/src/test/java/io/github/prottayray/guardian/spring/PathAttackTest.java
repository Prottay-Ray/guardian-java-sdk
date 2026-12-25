package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Somebody writes the path of a stage in every other way, to reach its handler without the stage before it. */
class PathAttackTest {

    private static final String REACHED = "the handler was reached";

    private static final List<String> WAYS = List.of(
            "/NAME",
            "/ENCODED",
            "/NAME/",
            "/NAME//",
            "/NAME/.",
            "/NAME/x/..",
            "/NAME/%2e",
            "/NAME/;a=b",
            "//NAME",
            "///NAME",
            "/./NAME",
            "/%2e/NAME",
            "/x/../NAME",
            "/x/%2e%2e/NAME",
            "/x/..;a=b/NAME",
            "/x//../NAME",
            "/;a=b/NAME",
            "/NAME;a=b",
            "/NAME;a=b/",
            "/NAME;",
            "/NAME.json",
            "/NAME%20",
            "/NAME%00",
            "/NAME%3Ba=b",
            "/NAME%2F",
            "/%2FNAME",
            "/NAME?a=b",
            "/NAME%3Fa=b",
            "/CAPITALS",
            "\\NAME",
            "/x\\..\\NAME",
            "/NAME#x");

    static Stream<List<String>> applications() {
        Stream<List<String>> all = Stream.of(
                List.of(),
                List.of("server.servlet.context-path=/shop"),
                List.of("spring.mvc.servlet.path=/api"),
                List.of("spring.mvc.pathmatch.matching-strategy=ant_path_matcher"),
                List.of("spring.mvc.pathmatch.matching-strategy=ant_path_matcher", "server.servlet.context-path=/shop"),
                List.of("spring.mvc.hiddenmethod.filter.enabled=true"));
        // Spring Boot 4 has only one way to compare paths.
        return all.filter(properties -> SpringBootVersion.getVersion().startsWith("3.")
                || !properties.toString().contains("ant_path_matcher"));
    }

    @ParameterizedTest
    @MethodSource("applications")
    void whenPathIsWrittenInAnotherWay_thenNoHandlerIsReached(List<String> properties) throws IOException {
        List<String> reached = new ArrayList<>();
        try (TestApplication application = TestApplication.start(
                List.of(flow(1).stage("start")
                        .stage(
                                "payments",
                                "requestMatcher",
                                "request.path == '/payments' || request.path == '/api/payments'")
                        .stage("plain", "requestMatcher", "request.path == '/plain'")
                        .build()),
                Handlers.class,
                properties.toArray(String[]::new))) {
            String prefix = properties.toString().contains("/shop") ? "/shop" : "";
            String mvc = prefix + (properties.toString().contains("/api") ? "/api" : "");
            URI address = URI.create(application.newBrowser().address());
            assertThat(send(address, "POST", mvc + "/free")).contains(REACHED);
            assertThat(send(address, "POST", prefix + "/free-servlet")).contains(REACHED);
            for (String path : waysToWrite(mvc, "payments")) {
                collect(reached, address, path);
            }
            for (String path : waysToWrite(prefix, "plain")) {
                collect(reached, address, path);
            }
        }

        assertThat(reached).isEmpty();
    }

    private static void collect(List<String> reached, URI address, String path) throws IOException {
        for (String method : List.of("POST", "HEAD", "ANYTHING")) {
            String response = send(address, method, path);
            if (response.contains(REACHED) || response.contains("X-Reached")) {
                reached.add(method + " " + path);
            }
        }
    }

    private static List<String> waysToWrite(String prefix, String name) {
        List<String> paths = new ArrayList<>(WAYS);
        paths.replaceAll(path -> prefix + path);
        if (!prefix.isEmpty()) {
            String start = prefix.substring(1);
            paths.addAll(List.of(
                    "//" + start + "/NAME",
                    "/./" + start + "/NAME",
                    "/x/../" + start + "/NAME",
                    "/" + start + ";a=b/NAME",
                    "/" + encodeFirst(start) + "/NAME"));
        }
        paths.add("http://somewhere.example" + prefix + "/NAME");
        paths.replaceAll(path -> path.replace("NAME", name)
                .replace("ENCODED", encodeFirst(name))
                .replace("CAPITALS", name.toUpperCase(Locale.ROOT)));
        return paths;
    }

    private static String encodeFirst(String text) {
        return "%" + Integer.toHexString(text.charAt(0)) + text.substring(1);
    }

    private static String send(URI address, String method, String path) throws IOException {
        try (Socket socket = new Socket(address.getHost(), address.getPort())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream()
                    .write((method + " " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\n"
                                    + "Connection: close\r\n\r\n")
                            .getBytes(StandardCharsets.ISO_8859_1));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(PaymentController.class)
    static class Handlers {

        @Bean
        ServletRegistrationBean<PlainServlet> plainServlet() {
            return new ServletRegistrationBean<>(new PlainServlet(), "/plain", "/free-servlet");
        }
    }

    /** Uses the path that the server has made simpler, unlike Spring. */
    static class PlainServlet extends HttpServlet {

        private static final long serialVersionUID = 1;

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.setHeader("X-Reached", "yes");
            response.getWriter().write(REACHED);
        }
    }

    @RestController
    static class PaymentController {

        @RequestMapping({"/payments", "/free"})
        String pay(HttpServletResponse response) {
            response.setHeader("X-Reached", "yes");
            return REACHED;
        }
    }
}
