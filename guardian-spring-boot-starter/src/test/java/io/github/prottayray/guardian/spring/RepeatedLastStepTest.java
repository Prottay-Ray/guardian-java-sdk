package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static io.github.prottayray.guardian.spring.TestApplication.WITH_SPRING_SECURITY;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// A customer sends the last step of a flow again, because its response got lost.
class RepeatedLastStepTest {

    private static final String ALICE = "alice";
    private static final String BOB = "bob";
    private static final List<SampleFlow> FLOWS = List.of(
            // Only the end of this run is in Redis.
            flow(1).stage("carts").stage("orders", "storagePolicy", "SERVER").build(),
            // This run is in Redis before its last stage.
            flow(2).stage("reservations", "storagePolicy", "SERVER")
                    .stage("reserved-orders")
                    .build());

    private static RedisServer redis;

    @BeforeAll
    static void startRedis() {
        redis = RedisServer.start();
    }

    @AfterAll
    static void stopRedis() {
        redis.close();
    }

    @Test
    void whenLastStepIsSentAgain_thenAnswerAsksToCheckAndOnlyItsUserLearnsIt() {
        try (TestApplication application = start(Shop.class)) {
            Browser browser = application.newBrowser();
            post(browser, ALICE, "/carts");
            Browser before = browser.copy();
            assertThat(post(browser, ALICE, "/orders?bookingId=7").statusCode()).isEqualTo(200);

            HttpResponse<String> again = post(before.copy(), ALICE, "/orders?bookingId=7");

            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body())
                    .isEqualTo("{\"type\":\"about:blank\",\"title\":\"Conflict\",\"status\":409,\"detail\":\"This step"
                            + " may already be done. Check whether it is, before you start again.\",\"code\":"
                            + "\"FLOW_RUN_OUTDATED\"}");
            for (String thief : new String[] {BOB, null}) {
                assertThat(post(before.copy(), thief, "/orders?bookingId=7").body())
                        .isEqualTo(post(application.newBrowser(), thief, "/orders?bookingId=7")
                                .body())
                        .contains("FLOW_RUN_NOT_FOUND");
            }
            assertThat(new Monitoring(application)
                            .metric("guardian_requests_total", "flow=\"Flow 1\"", "reason=\"outdated\""))
                    .isEqualTo(1);
        }
    }

    @Test
    void whenRunWasInRedisBeforeTheLastStep_thenAnswerAlsoSaysThatItMayBeDone() {
        try (TestApplication application = start(Shop.class)) {
            Browser browser = application.newBrowser();
            post(browser, ALICE, "/reservations");
            Browser before = browser.copy();
            assertThat(post(browser, ALICE, "/reserved-orders?bookingId=7").statusCode())
                    .isEqualTo(200);

            assertThat(post(before, ALICE, "/reserved-orders?bookingId=7").body())
                    .contains("or is already done. Check that before you start again.", "FLOW_RUN_NOT_FOUND")
                    // Nobody learns from the text whether there was a run.
                    .isEqualTo(post(application.newBrowser(), ALICE, "/reserved-orders?bookingId=7")
                            .body());
        }
    }

    // The example of docs/java-sdk/blocked-requests.md in guardian.
    @ParameterizedTest
    @ValueSource(strings = {"/carts /orders", "/reservations /reserved-orders"})
    void whenApplicationLooksForTheOrder_thenCustomerSeesItAndDoesNotStartAgain(String steps) {
        String first = steps.split(" ")[0];
        String last = steps.split(" ")[1] + "?bookingId=7";
        try (TestApplication application = start(ShopWithAnswers.class)) {
            Browser browser = application.newBrowser();
            post(browser, ALICE, first);
            Browser before = browser.copy();
            assertThat(post(browser, ALICE, last).statusCode()).isEqualTo(200);

            assertThat(targetOf(post(before.copy(), ALICE, last))).endsWith("/orders/order-7");
            assertThat(targetOf(post(before.copy(), BOB, last))).endsWith("/start-again?reason=FLOW_RUN_NOT_FOUND");
            assertThat(targetOf(post(before.copy(), null, last))).endsWith("/start-again?reason=FLOW_RUN_NOT_FOUND");
        }
    }

    private static TestApplication start(Class<?> configuration) {
        return TestApplication.startWithRedis(
                FLOWS,
                configuration,
                Monitoring.with(
                        WITH_SPRING_SECURITY,
                        "guardian.run.owner=authenticated-user",
                        "guardian.redis.host=" + redis.host(),
                        "guardian.redis.port=" + redis.port(),
                        "guardian.redis.timeout=2s"));
    }

    private static String targetOf(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(302);
        return response.headers().firstValue("Location").orElseThrow();
    }

    private static HttpResponse<String> post(Browser browser, @Nullable String user, String path) {
        String login = Base64.getEncoder().encodeToString((user + ":password").getBytes(StandardCharsets.UTF_8));
        String[] headers = user == null ? new String[0] : new String[] {"Authorization", "Basic " + login};
        return browser.send("POST", path, "application/json", new byte[0], headers);
    }

    record Order(String id) {}

    static class Orders {

        private final Map<String, Order> saved = new ConcurrentHashMap<>();

        void save(Principal customer, String bookingId) {
            saved.put(customer.getName() + " " + bookingId, new Order("order-" + bookingId));
        }

        Optional<Order> find(@Nullable Principal customer, @Nullable String bookingId) {
            return customer == null
                    ? Optional.empty()
                    : Optional.ofNullable(saved.get(customer.getName() + " " + bookingId));
        }
    }

    @RestController
    static class ShopController {

        private final Orders orders;

        ShopController(Orders orders) {
            this.orders = orders;
        }

        @PostMapping({"/carts", "/reservations"})
        void begin() {
            // Only the flow matters.
        }

        @PostMapping({"/orders", "/reserved-orders"})
        void order(Principal customer, @RequestParam String bookingId) {
            orders.save(customer, bookingId);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import({RunOwnerTest.Security.class, ShopController.class})
    static class Shop {

        @Bean
        Orders orders() {
            return new Orders();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(Shop.class)
    static class ShopWithAnswers {

        @Bean
        BlockedRequestHandler blockedRequestHandler(Orders orders) {
            return (request, response, reason) -> {
                Optional<Order> order = switch (reason) {
                    case FLOW_RUN_OUTDATED, FLOW_RUN_NOT_FOUND ->
                        orders.find(request.getUserPrincipal(), request.getParameter("bookingId"));
                    default -> Optional.empty();
                };
                response.sendRedirect(
                        order.map(found -> "/orders/" + found.id()).orElse("/start-again?reason=" + reason));
            };
        }
    }
}
