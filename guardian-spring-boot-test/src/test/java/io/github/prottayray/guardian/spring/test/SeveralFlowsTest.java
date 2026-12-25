package io.github.prottayray.guardian.spring.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/** Walks through flows on a real port, with everything that has to do with time. */
@SpringBootTest(
        classes = Shop.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.application.name=payment-service", "server.address=127.0.0.1"})
@GuardianFlows({"flows/booking.json", "classpath:flows/code.json"})
class SeveralFlowsTest {

    @Autowired
    GuardianTester guardian;

    @Value("${local.server.port}")
    int port;

    @Test
    void whenFlowIsNotChosen_thenMessageListsThem() {
        TestUser user = guardian.newUser();

        assertThatThrownBy(() -> user.after("Pay"))
                .hasMessage("This test has several flows. Choose one of [Booking, Code], as in user.in(\"Booking\")");
    }

    @Test
    void whenUserIsInTwoFlows_thenEachHasItsRun() {
        TestUser user = guardian.newUser();
        user.in("Booking").after("Create booking", Map.of("bookingId", 7));
        user.in("Code").after("Send code");

        assertThat(user.in("Booking")).isAt("Create booking").hasValue("bookingId", 7);
        assertThat(user.in("Code")).isAt("Send code");
    }

    @Test
    void whenUserWalksThroughFlow_thenDelaysAndLimitsHold() {
        TestUser user = guardian.newUser().in("Code");

        assertThat(send(user, "/codes")).isEqualTo(200);
        assertThat(send(user, "/codes/tries")).as("too early").isEqualTo(409);
        assertThatThrownBy(() -> assertThat(user).isAt("Try code"))
                .hasMessageContaining("but it is at \"Send code\"")
                .hasMessageContaining("Guardian did not count the last request");

        user.letTimePass(Duration.ofMinutes(1));
        assertThat(send(user, "/codes/tries")).isEqualTo(200);
        assertThat(send(user, "/opened")).as("not often enough").isEqualTo(409);
        user.letTimePass(Duration.ofMinutes(1));
        assertThat(send(user, "/codes/tries")).isEqualTo(200);
        user.letTimePass(Duration.ofMinutes(1));
        assertThat(send(user, "/codes/tries")).isEqualTo(200);
        user.letTimePass(Duration.ofMinutes(1));
        assertThat(send(user, "/codes/tries")).as("too often").isEqualTo(409);
        assertThat(user).isAt("Try code");

        assertThat(send(user, "/opened")).isEqualTo(200);
        assertThat(user).hasNoRun();
    }

    @Test
    void whenStageHasToRepeat_thenUserAfterItDidItOftenEnough() {
        TestUser user = guardian.newUser().in("Code").after("Try code");

        assertThat(send(user, "/opened")).isEqualTo(200);
    }

    @Test
    void whenRunInCookieExpires_thenUserHasNone() {
        TestUser user = guardian.newUser().in("Code").after("Send code");

        user.letTimePass(Duration.ofMinutes(11));

        assertThat(user).hasNoRun();
        assertThat(send(user, "/codes/tries")).isEqualTo(409);
        assertThatThrownBy(() -> user.letTimePass(Duration.ofSeconds(-1))).hasMessage("Time cannot go back");
    }

    private int send(TestUser user, String path) {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Cookie", "own=1; " + user.cookieHeader())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            return HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.discarding())
                    .statusCode();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }
}
