# Test your application

Your tests need no guardian-server, no keys and no Redis. Add one dependency:

```kotlin
testImplementation("io.github.prottay-ray:guardian-spring-boot-starter-test:1.0.0-SNAPSHOT")
```

With Maven:

```xml
<dependency>
    <groupId>io.github.prottay-ray</groupId>
    <artifactId>guardian-spring-boot-starter-test</artifactId>
    <version>1.0.0-SNAPSHOT</version>
    <scope>test</scope>
</dependency>
```

**Tests that are not about Guardian** need nothing else, also those with `@WebMvcTest`. The application starts without flows, and every request passes.

**Tests of a flow** use a file with its published version, such as `src/test/resources/flows/booking.json`. In the console, choose "Export as a file" in the menu of the version, and then "Export". If the flow is not in the console yet, [write the file by hand](flow-file.md#example). The user of a test can begin in the middle of a flow:

```java
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.prottayray.guardian.spring.test.GuardianFlows;
import io.github.prottayray.guardian.spring.test.GuardianTester;
import io.github.prottayray.guardian.spring.test.TestUser;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
// With Spring Boot 4: org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@GuardianFlows("flows/booking.json")
class PaymentTest {

    @Autowired MockMvc mvc;
    @Autowired GuardianTester guardian;

    @Test
    void paysForBooking() throws Exception {
        TestUser user = guardian.newUser().after("Create booking", Map.of("bookingId", 7, "price", 120));

        mvc.perform(post("/payments").cookie(user.cookie())).andExpect(status().isOk());

        assertThat(user).isAt("Pay").hasValue("paymentId", "p-1");
    }

    @Test
    void refusesPaymentWithoutBooking() throws Exception {
        TestUser user = guardian.newUser();

        mvc.perform(post("/payments").cookie(user.cookie())).andExpect(status().isConflict());

        assertThat(user).hasNoRun();
    }
}
```

- **Send `user.cookie()` with every request of the user.** It always stays the same, so you never have to take cookies from a response. A request without it comes from somebody else, such as a webhook. With a real port, send `user.cookieHeader()` as the header `Cookie`.
- **A refused request** mostly gets the status 409, or 503 when Guardian cannot check it. [The answer has a code](blocked-requests.md), such as `FLOW_VIOLATION` for a failed check.
- **To walk through a flow,** send one request after the other with the same user.
- **Several services:** the stage in `after` can belong to another service. So the test of one service begins where the one before it stops.
- **Time:** `user.letTimePass(Duration.ofMinutes(31))` tests cooldowns, limits and expiry without waiting. It makes the run of this user older, so tests can run in parallel.
- **Several flows:** list all files in `@GuardianFlows`, and say which one you mean with `user.in("Booking")`. They count as flows of one project.
- **When an assertion fails,** the message says where the run is, and why Guardian refused the last request.

These are the real filter, rules, expressions and encryption, and server-side storage runs the real scripts in memory. All flows are enforced, so the log says `blocked` where it says [`would block`](operation.md#log) in `MONITOR`. What the tests do not show is how your application behaves when Redis fails. For lookups, send the request without a cookie, and use other values in each test, because tests of one application context share the runs.

A production application cannot use any of this by accident: only the test framework of Spring reads it, and no property switches it on. [Decision 35](decisions.md#35-tests-without-guardian-server) explains the choices.
