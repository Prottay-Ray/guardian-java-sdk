package io.github.prottayray.guardian.spring;

import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** A payment needs a booking. */
@ExtendWith(OutputCaptureExtension.class)
class ProtectedApplicationTest {

    private static final String SAME_BOOKING = "request.body.bookingId == context.bookingId";
    private static final String BOOKING_42 = "{\"bookingId\": 42}";
    private static final String COOKIE = "__Host-guardian-1";

    private static TestApplication application;

    private final Browser browser = application.newBrowser();

    @BeforeAll
    static void startApplication() {
        application = TestApplication.start(List.of(
                flow(1).stage("bookings")
                        .stage("payments", "requestValidator", SAME_BOOKING)
                        .build(),
                flow(2).mode("MONITOR")
                        .stage("monitored-bookings")
                        .stage("monitored-payments", "requestValidator", SAME_BOOKING)
                        .build(),
                flow(3).mode("CONTEXT_ONLY")
                        .stage("context-only-bookings")
                        .stage("context-only-payments", "requestValidator", SAME_BOOKING)
                        .build(),
                flow(4).stage("huge-context").stage("payments-4").build(),
                flow(5).mode("MONITOR")
                        .stage("monitored-huge-context")
                        .stage("payments-5")
                        .build(),
                flow(6).stage("large-context").stage("payments-6").build(),
                flow(7).mode("MONITOR")
                        .stage("echo")
                        .stage("payments", "resolutionPolicy", "COOKIE_ONLY")
                        .build()));
    }

    @AfterAll
    static void stopApplication() {
        application.close();
    }

    @Test
    void whenPaymentHasNoBooking_thenItIsBlocked(CapturedOutput output) {
        HttpResponse<String> response = browser.post("/payments", BOOKING_42);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type")).contains("application/problem+json");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.body())
                .isEqualTo(
                        "{\"type\":\"about:blank\",\"title\":\"Conflict\",\"status\":409,\"detail\":\"This step has"
                                + " no beginning, took too long, or is already done. Check that before you start again.\",\"code\":\"FLOW_RUN_NOT_FOUND\"}");
        assertThat(output).contains("Flow \"Flow 1\" (ID 1) blocked a request for stage \"payments\": ");
    }

    @Test
    void whenPaymentFollowsItsBooking_thenItReceivesTheContext() {
        HttpResponse<String> booking = browser.post("/bookings");

        assertThat(booking.headers().allValues("Set-Cookie"))
                .singleElement()
                .asString()
                .startsWith(COOKIE + "=")
                .contains("; Path=/;", "; Secure", "; HttpOnly", "; SameSite=Lax", "; Max-Age=")
                .doesNotContain("Domain");
        HttpResponse<String> payment = browser.post("/payments", BOOKING_42);
        assertThat(payment.statusCode()).isEqualTo(200);
        assertThat(payment.body()).contains("\"paid\":42", "\"flows\":[\"Flow 1\"]", "\"received\":{\"bookingId\":42}");
        assertThat(browser.cookies()).isEmpty();
        assertThat(browser.post("/payments", BOOKING_42).statusCode()).isEqualTo(409);
    }

    @Test
    void whenPaymentIsForAnotherBooking_thenItIsBlockedAndTheRightOneStillWorks() {
        browser.post("/bookings");

        HttpResponse<String> wrong = browser.post("/payments", "{\"bookingId\": 43}");

        assertThat(wrong.statusCode()).isEqualTo(409);
        assertThat(wrong.body()).contains("\"code\":\"FLOW_VIOLATION\"");
        assertThat(browser.post("/payments", BOOKING_42).statusCode()).isEqualTo(200);
    }

    @Test
    void whenFlowIsMonitored_thenEverythingPassesAndIsReported(CapturedOutput output) {
        HttpResponse<String> response = browser.post("/monitored-payments", "{\"bookingId\": 1}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"paid\":0");
        assertThat(output).contains("Flow \"Flow 2\" (ID 2) would block a request for stage \"monitored-payments\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"monitored", "context-only"})
    void whenFlowIsNotEnforced_thenContextIsStillCarried(String mode) {
        browser.post("/" + mode + "-bookings");

        assertThat(browser.post("/" + mode + "-payments", BOOKING_42).body()).contains("\"paid\":42");
    }

    @Test
    void whenCookieIsChangedOrFromAnotherFlow_thenRequestIsBlocked() {
        browser.post("/bookings");
        String cookie = browser.cookies().get(COOKIE);
        char last = cookie.charAt(cookie.length() - 2);
        String changed = cookie.substring(0, cookie.length() - 2)
                + (last == 'A' ? 'B' : 'A')
                + cookie.substring(cookie.length() - 1);
        browser.post("/monitored-bookings");

        for (String value : List.of(changed, browser.cookies().get("__Host-guardian-2"), "", "x")) {
            browser.cookies().put(COOKIE, value);
            assertThat(browser.post("/payments", BOOKING_42).body()).contains("FLOW_RUN_NOT_FOUND");
        }
    }

    @Test
    void whenTwoUsersShareNothing_thenRunsAreSeparate() {
        browser.post("/bookings");

        assertThat(application.newBrowser().post("/payments", BOOKING_42).statusCode())
                .isEqualTo(409);
    }

    @Test
    void whenRequestBelongsToTwoFlows_thenBothRunsMoveOn() {
        browser.post("/bookings");
        browser.post("/echo");

        HttpResponse<String> payment = browser.post("/payments", BOOKING_42);

        assertThat(payment.body()).contains("\"paid\":42", "\"flows\":[\"Flow 1\",\"Flow 7\"]");
        assertThat(browser.cookies()).isEmpty();
    }

    @Test
    void whenContextDoesNotFit_thenOnlyTheEnforcedHandlerFails(CapturedOutput output) {
        assertThat(browser.post("/huge-context").statusCode()).isEqualTo(500);
        assertThat(output).contains("The context does not fit in the cookie after stage \"huge-context\"");

        assertThat(browser.post("/monitored-huge-context").statusCode()).isEqualTo(200);
        assertThat(output).contains("The context does not fit in the cookie after stage \"monitored-huge-context\"");
        assertThat(browser.cookies()).containsOnlyKeys("__Host-guardian-5");
    }

    @Test
    void whenHeadersAreNearlyFull_thenApplicationStaysReachable(CapturedOutput output) {
        browser.cookies().put("application", "x".repeat(5_500));

        assertThat(browser.post("/large-context").statusCode()).isEqualTo(200);

        assertThat(browser.cookies()).containsOnlyKeys("application");
        assertThat(output)
                .contains("The cookie __Host-guardian-6 with", "was not set, so the user has to start the flow again.");
        assertThat(browser.post("/echo").statusCode()).isEqualTo(200);
    }

    @Test
    void whenNewCookieNeedsRoom_thenCookiesOfOtherFlowsAreRemoved() {
        browser.post("/bookings");
        browser.cookies().put("application", "x".repeat(3_700));

        browser.post("/large-context");

        assertThat(browser.cookies()).containsOnlyKeys("application", "__Host-guardian-6");
    }

    @ParameterizedTest
    @CsvSource({"POST, cross-site, true", "POST, same-origin, false"})
    void whenCookieIsMissingBecauseOfAnotherSite_thenLogExplainsIt(
            String method, String site, boolean explained, CapturedOutput output) {
        int before = output.getOut().length();

        browser.send(method, "/payments", "application/json", new byte[0], "Sec-Fetch-Site", site);

        assertThat(output.getOut().substring(before).contains("Another site sent this POST"))
                .isEqualTo(explained);
        assertThat(Map.copyOf(browser.cookies())).isEmpty();
    }
}
