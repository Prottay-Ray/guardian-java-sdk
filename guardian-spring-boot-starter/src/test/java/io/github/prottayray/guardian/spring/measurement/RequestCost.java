package io.github.prottayray.guardian.spring.measurement;

import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import io.github.prottayray.guardian.spring.FlowContext;
import io.github.prottayray.guardian.spring.TestApplication;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Measures how long the filter of Guardian takes for one request, with 50 flows that have 20
 * versions of 15 stages each. Run it with
 * {@code ./gradlew measureRequests}. {@code docs/operation.md} has the results.
 */
public final class RequestCost {

    private static final int FLOWS = 50;
    private static final int FLOW_WITH_LOOKUP = 3;
    private static final int STAGES = 15;
    private static final int VERSIONS = Integer.getInteger("versions", 20);
    private static final int WARM_UP_ROUNDS = 2;
    private static final int ROUNDS = 5;
    private static final int USERS = 2_000;
    private static final double NANOSECONDS = 1_000_000.0;

    private final Filter filter;
    private final FlowContext flowContext;
    private int lastId;

    private RequestCost(Filter filter, FlowContext flowContext) {
        this.filter = filter;
        this.flowContext = flowContext;
    }

    /** Starts the measurement. The arguments are more properties for the application. */
    public static void main(String... arguments) throws IOException, ServletException {
        try (RedisServer redis = RedisServer.start();
                TestApplication application = TestApplication.startWithRedis(
                        flows(),
                        Stream.concat(
                                        Stream.of(
                                                "guardian.redis.host=" + redis.host(),
                                                "guardian.redis.port=" + redis.port(),
                                                "guardian.redis.timeout=5s",
                                                "logging.level.root=warn"),
                                        Stream.of(arguments))
                                .toArray(String[]::new))) {
            RequestCost cost = new RequestCost(
                    application
                            .bean("guardianFilter", FilterRegistrationBean.class)
                            .getFilter(),
                    application.bean("guardianFlowContext", FlowContext.class));
            cost.measure(List.of(
                    new Case("No flow", 0, "/products"),
                    new Case("CLIENT", 0, "/flow-1/stage-1", "/flow-1/stage-2"),
                    new Case("SERVER", 0, "/flow-2/stage-1", "/flow-2/stage-2"),
                    // Only the webhook. The request before it makes the value known.
                    new Case("Lookup", 1, "/flow-3/stage-1", "/flow-3/stage-2")));
        }
    }

    static List<SampleFlow> flows() {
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
            String name = "flow-" + flow + "/stage-" + stage;
            if (flow == FLOW_WITH_LOOKUP && stage == 1) {
                builder.stage(name, "storagePolicy", "SERVER", "indexParams", "{'id': [context.id]}");
            } else if (flow == FLOW_WITH_LOOKUP && stage == 2) {
                builder.stage(
                        name,
                        "storagePolicy",
                        "SERVER",
                        "resolutionPolicy",
                        "IDENTIFIER_ONLY",
                        "lookupParams",
                        "{'id': [request.body.id]}");
            } else {
                builder.stage(name, "storagePolicy", flow == 2 ? "SERVER" : "CLIENT");
            }
        }
        return builder.build();
    }

    /**
     * The requests of one user.
     *
     * @param first the first request whose time counts
     */
    private record Case(String name, int first, String... paths) {}

    // In short turns. A computer moves a program that waits for Redis for long to slow cores, and everything takes
    // several times as long.
    private void measure(List<Case> cases) throws IOException, ServletException {
        Map<String, LongStream> times = new LinkedHashMap<>();
        for (int round = -WARM_UP_ROUNDS; round < ROUNDS; round++) {
            for (Case user : cases) {
                LongStream measured = LongStream.of(sendMany(user));
                if (round >= 0) {
                    times.merge(user.name(), measured, LongStream::concat);
                }
            }
        }
        times.forEach((name, all) -> print(name, all.toArray()));
    }

    private long[] sendMany(Case user) throws IOException, ServletException {
        long[] times = new long[USERS];
        for (int number = 0; number < USERS; number++) {
            times[number] = send(user);
        }
        return times;
    }

    private static void print(String name, long... times) {
        Arrays.sort(times);
        System.out.printf(
                "%-8s median %.3f ms, 99%% %.3f ms%n",
                name, times[times.length / 2] / NANOSECONDS, times[times.length * 99 / 100] / NANOSECONDS);
    }

    /** Sends the requests of one user and returns the average time of one. */
    private long send(Case user) throws IOException, ServletException {
        MockHttpServletResponse previous = new MockHttpServletResponse();
        long time = 0;
        int id = ++lastId;
        FilterChain application = (request, response) -> {
            flowContext.put("id", id);
            response.getOutputStream().write(new byte[] {'{', '}'});
        };
        for (int number = 0; number < user.paths().length; number++) {
            String path = user.paths()[number];
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            request.addHeader("Content-Type", "application/json");
            request.setContent(("{\"id\": " + id + "}").getBytes(StandardCharsets.UTF_8));
            request.setCookies(previous.getCookies());
            MockHttpServletResponse response = new MockHttpServletResponse();
            long begin = System.nanoTime();
            filter.doFilter(request, response, application);
            time += number < user.first() ? 0 : System.nanoTime() - begin;
            if (response.getStatus() != 200) {
                throw new IllegalStateException(path + " was blocked");
            }
            previous = response;
        }
        return time / (user.paths().length - user.first());
    }
}
