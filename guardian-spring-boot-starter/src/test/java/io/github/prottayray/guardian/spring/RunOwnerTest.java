package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static io.github.prottayray.guardian.spring.TestApplication.WITH_SPRING_SECURITY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.prottayray.guardian.fixture.RedisServer;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/** Runs that belong to a user, in an application with the real filters of Spring Security. */
@ExtendWith(OutputCaptureExtension.class)
class RunOwnerTest {

    private static final String ALICE = "alice";
    private static final String BOB = "bob";
    private static final String NOBODY = null;
    private static final String OWNER = "guardian.run.owner=authenticated-user";
    private static final int ROUNDS = 20;
    private static final List<SampleFlow> FLOWS = List.of(
            flow(1).stage("bookings").stage("payments").stage("echo").build(),
            flow(2).stage("callable", "storagePolicy", "SERVER")
                    .stage("servlet-async", "storagePolicy", "SERVER")
                    .stage("writer", "storagePolicy", "SERVER")
                    .stage("redirect")
                    .build(),
            flow(3).mode("MONITOR")
                    .stage("monitored-bookings")
                    .stage("monitored-payments")
                    .build());

    private static RedisServer redis;
    private static TestApplication application;

    @BeforeAll
    static void startApplication() {
        redis = RedisServer.start();
        application = TestApplication.startWithRedis(
                FLOWS,
                Security.class,
                Monitoring.with(
                        WITH_SPRING_SECURITY,
                        OWNER,
                        "guardian.redis.host=" + redis.host(),
                        "guardian.redis.port=" + redis.port(),
                        "guardian.redis.timeout=2s"));
    }

    @AfterAll
    static void stopApplication() {
        application.close();
        redis.close();
    }

    @Test
    void whenCookieIsStolen_thenItIsWorthlessForEverybodyElse(CapturedOutput output) {
        Browser browser = application.newBrowser();
        assertThat(post(browser, ALICE, "/bookings").statusCode()).isEqualTo(200);

        for (String thief : new String[] {BOB, NOBODY}) {
            HttpResponse<String> answer = post(browser.copy(), thief, "/payments");
            assertThat(answer.statusCode()).isEqualTo(409);
            assertThat(answer.body())
                    .isEqualTo(
                            post(application.newBrowser(), thief, "/payments").body())
                    .contains("FLOW_RUN_NOT_FOUND");
        }

        assertThat(post(browser, ALICE, "/payments").body()).contains("\"paid\":42");
        assertThat(new Monitoring(application).metric("guardian_requests_total", "flow=\"Flow 1\"", "reason=\"owner\""))
                .isGreaterThanOrEqualTo(2);
        assertThat(output)
                .contains("its run belongs to another user than the one who is signed in")
                .doesNotContain(ALICE)
                .doesNotContain(BOB);
    }

    @Test
    void whenUserSignsInAndOutWithSession_thenOnlyTheyCanGoOn() {
        Browser browser = application.newBrowser();
        browser.post("/bookings");
        signIn(browser, ALICE);
        assertThat(browser.post("/payments").body()).contains("\"paid\":42");

        browser.post("/logout");
        assertThat(browser.post("/echo").body()).contains("FLOW_RUN_NOT_FOUND");
        signIn(browser, BOB);
        assertThat(browser.post("/echo").body()).contains("FLOW_RUN_NOT_FOUND");
        browser.post("/logout");
        signIn(browser, ALICE);

        assertThat(browser.post("/echo").statusCode()).isEqualTo(200);
    }

    @Test
    void whenRequestIsAsynchronous_thenItsRunBelongsToTheUserToo() {
        Browser browser = application.newBrowser();
        for (String stage : List.of("/callable", "/servlet-async", "/writer")) {
            assertThat(post(browser, ALICE, stage).statusCode()).as(stage).isEqualTo(200);
            assertThat(post(browser.copy(), BOB, "/redirect").body())
                    .as("after " + stage)
                    .contains("FLOW_RUN_NOT_FOUND");
        }
        assertThat(post(browser, ALICE, "/redirect").statusCode()).isEqualTo(302);
    }

    @Test
    void whenFlowIsMonitored_thenAnotherUserPassesWithoutTheContext() {
        Browser browser = application.newBrowser();
        post(browser, ALICE, "/monitored-bookings");

        HttpResponse<String> answer = post(browser.copy(), BOB, "/monitored-payments");

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.body()).contains("\"paid\":0");
        assertThat(post(browser, ALICE, "/monitored-payments").body()).contains("\"paid\":42");
    }

    /** The proof that a run in Redis never belongs to two users. */
    @Test
    void whenTwoUsersTakeTheRunAtTheSameMoment_thenOnlyOneGetsIt() throws Exception {
        ExecutorService users = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < ROUNDS; round++) {
                Browser browser = application.newBrowser();
                assertThat(browser.post("/callable").statusCode()).isEqualTo(200);
                List<Future<Integer>> answers = new ArrayList<>();
                for (String user : List.of(ALICE, BOB)) {
                    answers.add(users.submit(
                            () -> post(browser.copy(), user, "/servlet-async").statusCode()));
                }
                int alice = answers.get(0).get();
                int bob = answers.get(1).get();

                assertThat(List.of(alice, bob)).containsExactlyInAnyOrder(200, 409);
                assertThat(post(browser.copy(), alice == 200 ? BOB : ALICE, "/writer")
                                .body())
                        .contains("FLOW_RUN_NOT_FOUND");
                assertThat(post(browser.copy(), alice == 200 ? ALICE : BOB, "/writer")
                                .statusCode())
                        .isEqualTo(200);
            }
        } finally {
            users.shutdownNow();
        }
    }

    @Test
    void whenApplicationHasProvider_thenItDecidesAlone(CapturedOutput output) {
        try (TestApplication own = TestApplication.start(FLOWS, HeaderProvider.class)) {
            Browser browser = own.newBrowser();
            assertThat(withHeader(browser, "carol", "/bookings").statusCode()).isEqualTo(200);

            assertThat(withHeader(browser.copy(), "dave", "/payments").body()).contains("FLOW_RUN_NOT_FOUND");
            assertThat(withHeader(browser.copy(), "broken", "/payments").body()).contains("FLOW_UNAVAILABLE");
            assertThat(withHeader(browser.copy(), "null", "/payments").body()).contains("FLOW_UNAVAILABLE");
            assertThat(withHeader(browser, "carol", "/payments").statusCode()).isEqualTo(200);
        }
        assertThat(output)
                .contains("cannot be checked, because the RunOwnerProvider ")
                .contains(" failed with java.lang.IllegalStateException at ")
                .contains(" returned null. Return Optional.empty() when nobody is signed in")
                .doesNotContain("carol", "dave", "the private message");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            -50  | async,error,request
            -10  | async,error,request
            -100 | async
            """)
    void whenGuardianWouldNotSeeTheUser_thenApplicationDoesNotStart(
            int order, String dispatcherTypes, CapturedOutput output) {
        assertThatThrownBy(() -> TestApplication.start(
                        FLOWS,
                        Security.class,
                        WITH_SPRING_SECURITY,
                        OWNER,
                        "spring.security.filter.order=" + order,
                        "spring.security.filter.dispatcher-types=" + dispatcherTypes))
                .isNotNull();

        assertThat(output)
                .contains("APPLICATION FAILED TO START")
                .contains("- guardian.run.owner is authenticated-user, but the filter of Spring Security does not run"
                        + " before the one of Guardian")
                .contains("Set spring.security.filter.order to a number below -50");
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "true"})
    void whenFilterOfSpringSecurityIsNotRegistered_thenApplicationDoesNotStart(boolean isLazy, CapturedOutput output) {
        assertThatThrownBy(() -> TestApplication.start(FLOWS, OWNER, "spring.main.lazy-initialization=" + isLazy))
                .isNotNull();

        assertThat(output)
                .contains("APPLICATION FAILED TO START")
                .contains("- guardian.run.owner is authenticated-user, but the filter of Spring Security is not"
                        + " registered");
    }

    @Test
    void whenPropertyAndProviderAreBothThere_thenApplicationDoesNotStart(CapturedOutput output) {
        assertThatThrownBy(() -> TestApplication.start(FLOWS, HeaderProvider.class, OWNER))
                .isNotNull();

        assertThat(output).contains("- guardian.run.owner is set, but the application also has the RunOwnerProvider ");
    }

    private static HttpResponse<String> post(Browser browser, String user, String path) {
        String login = Base64.getEncoder().encodeToString((user + ":password").getBytes(StandardCharsets.UTF_8));
        String[] headers = user == null ? new String[0] : new String[] {"Authorization", "Basic " + login};
        return browser.send("POST", path, "application/json", new byte[0], headers);
    }

    private static HttpResponse<String> withHeader(Browser browser, String user, String path) {
        return browser.send("POST", path, "application/json", new byte[0], "X-User", user);
    }

    private static void signIn(Browser browser, String user) {
        byte[] form = ("username=" + user + "&password=password").getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> answer = browser.send("POST", "/login", "application/x-www-form-urlencoded", form);
        assertThat(answer.headers().firstValue("Location")).get().asString().doesNotContain("error");
    }

    @Configuration(proxyBeanMethods = false)
    static class Security {

        @Bean
        SecurityFilterChain security(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .httpBasic(Customizer.withDefaults())
                    .formLogin(Customizer.withDefaults())
                    .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                    .build();
        }

        @Bean
        UserDetailsService users() {
            return new InMemoryUserDetailsManager(user(ALICE), user(BOB));
        }

        private static UserDetails user(String name) {
            return User.withUsername(name)
                    .password("{noop}password")
                    .roles("USER")
                    .build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class HeaderProvider {

        @Bean
        RunOwnerProvider ownerFromHeader() {
            return request -> {
                String user = request.getHeader("X-User");
                if ("broken".equals(user)) {
                    throw new IllegalStateException("the private message");
                }
                return "null".equals(user) ? null : Optional.ofNullable(user);
            };
        }
    }
}
