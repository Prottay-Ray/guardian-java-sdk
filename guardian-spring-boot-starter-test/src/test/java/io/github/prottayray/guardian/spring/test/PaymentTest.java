package io.github.prottayray.guardian.spring.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

// What docs/java-sdk/testing.md of guardian shows, with the service in the middle of a flow.
@SpringBootTest(classes = Shop.class, properties = "spring.application.name=payment-service")
@UsesMockMvc
@GuardianFlows("flows/booking.json")
class PaymentTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    GuardianTester guardian;

    private final String paymentId = UUID.randomUUID().toString();

    @Test
    void whenUserIsAfterStageOfOtherService_thenNextStageWorks() throws Exception {
        TestUser user = guardian.newUser().after("Create booking", Map.of("bookingId", 7, "price", 120));

        mvc.perform(pay(120).cookie(user.cookie())).andExpect(status().isOk());

        assertThat(user)
                .isAt("Pay")
                .hasValue("paymentId", paymentId)
                .hasValue("bookingId", 7)
                .hasNoValue("note");
    }

    @Test
    void whenOrderIsWrong_thenRequestIsRefused() throws Exception {
        TestUser user = guardian.newUser();

        mvc.perform(pay(120).cookie(user.cookie()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FLOW_RUN_NOT_FOUND"));

        assertThat(user).hasNoRun();
        assertThatThrownBy(() -> assertThat(user).isAt("Pay"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Expected the run at stage \"Pay\", but there is no run of \"Booking\"")
                .hasMessageContaining("stage \"Pay\": the request has no cookie of this flow");
    }

    @Test
    void whenCheckFails_thenRunStaysAndMessageSaysWhy() throws Exception {
        TestUser user = guardian.newUser().after("Create booking", Map.of("bookingId", 7, "price", 120));

        mvc.perform(pay(1).cookie(user.cookie())).andExpect(status().isConflict());

        assertThat(user).isAt("Create booking");
        assertThatThrownBy(() -> assertThat(user).as("after paying").isAt("Pay"))
                .hasMessageStartingWith(
                        "[after paying] Expected the run at stage \"Pay\", but it is at \"Create booking\"")
                .hasMessageContaining("request check");
    }

    @Test
    void whenWebhookHasNoCookie_thenItFindsRunOfUser() throws Exception {
        TestUser user = guardian.newUser().after("Pay", Map.of("bookingId", 7, "paymentId", paymentId));

        mvc.perform(asyncDispatch(mvc.perform(json("/payments/received", "{\"paymentId\": \"" + paymentId + "\"}"))
                        .andReturn()))
                .andExpect(status().isOk());

        assertThat(user).isAt("Payment received").hasValue("bookingId", 7);
    }

    @Test
    void whenTimePasses_thenOnlyRunOfThisUserExpires() throws Exception {
        TestUser user = guardian.newUser().after("Pay", Map.of("paymentId", paymentId));
        TestUser other = guardian.newUser().after("Pay", Map.of("paymentId", "other " + paymentId));

        user.letTimePass(Duration.ofMinutes(29));
        assertThat(user).isAt("Pay");
        user.letTimePass(Duration.ofMinutes(2));

        assertThat(user).hasNoRun();
        assertThat(other).isAt("Pay");
        mvc.perform(json("/payments/received", "{\"paymentId\": \"" + paymentId + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void whenManyUsersPayAtTheSameTime_thenNobodyDisturbsAnother() throws Exception {
        List<Callable<TestUser>> payments = IntStream.range(0, 200)
                .<Callable<TestUser>>mapToObj(number -> () -> {
                    TestUser user =
                            guardian.newUser().after("Create booking", Map.of("bookingId", number, "price", 120));
                    mvc.perform(pay(120).cookie(user.cookie())).andExpect(status().isOk());
                    assertThat(user).isAt("Pay").hasValue("bookingId", number);
                    return user.letTimePass(Duration.ofMinutes(number % 2 == 0 ? 31 : 1));
                })
                .toList();

        ExecutorService threads = Executors.newFixedThreadPool(8);
        try {
            List<Future<TestUser>> users = threads.invokeAll(payments);
            for (int number = 0; number < users.size(); number++) {
                TestUser user = users.get(number).get();
                if (number % 2 == 0) {
                    assertThat(user).hasNoRun();
                } else {
                    assertThat(user).isAt("Pay").hasValue("bookingId", number);
                }
            }
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    void whenRunIsNotPossible_thenAfterSaysWhy() {
        TestUser user = guardian.newUser();

        assertThatThrownBy(() -> user.after("Pya"))
                .hasMessage("The flow \"Booking\" has no stage \"Pya\". Its stages are [Create booking, Pay,"
                        + " Payment received, Confirm booking]");
        assertThatThrownBy(() -> user.after("Confirm booking")).hasMessageContaining("A run ends with the last stage");
        assertThatThrownBy(() -> user.after("Create booking", Map.of("note", "x")))
                .hasMessageContaining("only keeps the values");
        assertThatThrownBy(() -> user.after("Pay", Map.of("paymentId", new Object())))
                .hasMessageContaining("cannot be stored in a flow");
        assertThatThrownBy(() -> user.after("Pay", Map.of("text", "x".repeat(20_000))))
                .hasMessageContaining("too large for server-side storage");
        assertThatThrownBy(() -> user.in("Boking")).hasMessage("There is no flow \"Boking\". This test has [Booking]");
        assertThat(user).hasNoRun();
    }

    @Test
    void whenAssertionFails_thenMessageHelps() {
        TestUser user = guardian.newUser().after("Pay", Map.of("bookingId", 7));

        assertThatThrownBy(() -> assertThat(user).isAt("Create booking"))
                .hasMessageContaining("but it is at \"Pay\"")
                .hasMessageContaining("No request of this user came to Guardian");
        assertThatThrownBy(() -> assertThat(user).isAt("Confirm booking")).hasMessageContaining("Use hasNoRun()");
        assertThatThrownBy(() -> assertThat(user).isAt("Pya")).hasMessageContaining("has no stage \"Pya\"");
        assertThatThrownBy(() -> assertThat(user).hasNoRun())
                .hasMessageContaining("Expected no run, but it is at \"Pay\"");
        assertThatThrownBy(() -> assertThat(user).hasValue("bookingId", "7"))
                .hasMessageContaining("Expected the value \"bookingId\" to be \"7\", but it is 7 (Long)");
        assertThatThrownBy(() -> assertThat(user).hasValue("price", 1))
                .hasMessageContaining("but it is missing. The run has the values [bookingId]");
        assertThatThrownBy(() -> assertThat(user).hasNoValue("bookingId")).hasMessageContaining("but it is 7 (Long)");
        assertThatThrownBy(() -> assertThat(guardian.newUser()).hasValue("bookingId", 7))
                .hasMessageContaining("Expected a run, but there is no run of \"Booking\"");
    }

    @Test
    void whenUserComesFromElsewhere_thenRequestFailsWithReason() {
        assertThatThrownBy(() -> mvc.perform(pay(1).header("Cookie", "guardian-test-user=unknown")
                        .cookie(new jakarta.servlet.http.Cookie("guardian-test-user", "unknown"))))
                .hasMessageContaining("another application context");
    }

    // Has the flows of the class around it.
    @Nested
    class InsideAnotherClass {

        @Test
        void whenTestIsNested_thenItHasSameFlows() {
            assertThat(guardian.newUser().after("Pay")).isAt("Pay");
        }
    }

    private MockHttpServletRequestBuilder pay(int amount) {
        return json("/payments", "{\"amount\": " + amount + ", \"paymentId\": \"" + paymentId + "\"}");
    }

    private static MockHttpServletRequestBuilder json(String path, String body) {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
