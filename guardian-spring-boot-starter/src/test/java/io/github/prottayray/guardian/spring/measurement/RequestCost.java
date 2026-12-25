package io.github.prottayray.guardian.spring.measurement;

import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import io.github.prottayray.guardian.spring.TestApplication;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Measures how long the filter of Guardian takes for one request, with 50 flows that have 20
 * versions of 15 stages each. Run it with
 * {@code ./gradlew measureRequests}. The README has the results.
 */
public final class RequestCost {

    private static final int FLOWS = 50;
    private static final int STAGES = 15;
    private static final int VERSIONS = Integer.getInteger("versions", 20);
    private static final int WARM_UP = 20_000;
    private static final int REQUESTS = 20_000;
    private static final double NANOSECONDS = 1_000_000.0;
    private static final FilterChain APPLICATION =
            (request, response) -> response.getOutputStream().write(new byte[] {'{', '}'});

    private final Filter filter;

    private RequestCost(Filter filter) {
        this.filter = filter;
    }

    /** Starts the measurement. */
    public static void main(String... arguments) throws IOException, ServletException {
        try (RedisServer redis = RedisServer.start();
                TestApplication application = TestApplication.start(
                        flows(),
                        "guardian.redis.host=" + redis.host(),
                        "guardian.redis.port=" + redis.port(),
                        "guardian.redis.timeout=5s",
                        "logging.level.root=warn")) {
            RequestCost cost = new RequestCost(application
                    .bean("guardianFilter", FilterRegistrationBean.class)
                    .getFilter());
            cost.measure("No flow", "/products");
            cost.measure("CLIENT", "/flow-1/stage-1", "/flow-1/stage-2");
            cost.measure("SERVER", "/flow-2/stage-1", "/flow-2/stage-2");
        }
    }

    private static List<SampleFlow> flows() {
        List<SampleFlow> flows = new ArrayList<>();
        for (int flow = 1; flow <= FLOWS; flow++) {
            for (int version = 1; version <= VERSIONS; version++) {
                flows.add(flow(flow, version));
            }
        }
        return flows;
    }

    /** The older versions have the same stages, as most versions of a real flow do. */
    private static SampleFlow flow(int flow, int version) {
        FlowBuilder builder = FlowBuilder.flow(flow).version(flow * 1_000 + version, flow * 1_000 + VERSIONS);
        for (int stage = 1; stage <= STAGES; stage++) {
            builder.stage("flow-" + flow + "/stage-" + stage, "storagePolicy", flow == 2 ? "SERVER" : "CLIENT");
        }
        return builder.build();
    }

    private void measure(String name, String... paths) throws IOException, ServletException {
        for (int number = 0; number < WARM_UP / paths.length; number++) {
            send(paths);
        }
        long[] times = new long[REQUESTS / paths.length];
        for (int number = 0; number < times.length; number++) {
            times[number] = send(paths);
        }
        Arrays.sort(times);
        System.out.printf(
                "%-8s median %.3f ms, 99%% %.3f ms%n",
                name, times[times.length / 2] / NANOSECONDS, times[times.length * 99 / 100] / NANOSECONDS);
    }

    /** Sends the requests of one user and returns the average time of one. */
    private long send(String... paths) throws IOException, ServletException {
        MockHttpServletResponse previous = new MockHttpServletResponse();
        long time = 0;
        for (String path : paths) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            request.addHeader("Content-Type", "application/json");
            request.setContent("{\"id\": 1}".getBytes(StandardCharsets.UTF_8));
            request.setCookies(previous.getCookies());
            MockHttpServletResponse response = new MockHttpServletResponse();
            long begin = System.nanoTime();
            filter.doFilter(request, response, APPLICATION);
            time += System.nanoTime() - begin;
            if (response.getStatus() != 200) {
                throw new IllegalStateException(path + " was blocked");
            }
            previous = response;
        }
        return time / paths.length;
    }
}
