# guardian-java-sdk

The Java SDK for Guardian. It runs inside your backend services and makes sure that requests follow the flows you defined, such as *create booking → pay → confirm*. It also carries values, such as a booking ID, from one request to the next.

You build and publish flows in [guardian-console](https://github.com/Prottay-Ray/guardian-console), and [guardian-server](https://github.com/Prottay-Ray/guardian-server) stores them. The SDK loads them in the background, so no request waits for the server. The state of a user in a flow, the **run**, is encrypted, and either the client of the user or your services keep it.

> **Status, 25 December 2026:** everything described here works, but the SDK is not released yet.

| I want to | Read |
|---|---|
| Try it | [Use it](#use-it) |
| Test an application that uses it | [Test your application](#test-your-application) |
| Count a stage exactly once, or connect a webhook | [Server-side storage](docs/redis.md) |
| Protect runs of users who sign in | [Let a run belong to its user](docs/users.md) |
| Use Spring Security, a proxy, CORS, virtual threads or a native image | [Applications of every kind](docs/applications.md) |
| See metrics, health and costs | [Run Guardian in production](docs/operation.md) |
| Know how it works inside | [How Guardian works](docs/how-it-works.md) and [the decisions](docs/decisions.md) |

## Use it

The SDK needs Java 17 or later, and a Servlet application with Spring Boot 3.5 or 4. We recommend Spring Boot 4, because 3.5 [no longer gets free security updates](SECURITY.md).

It is not published yet, so install it into your local Maven repository first:

```bash
./gradlew publishToMavenLocal
```

Add the starter. It is the only dependency you need, unless a flow uses [server-side storage](#choose-who-keeps-a-run).

```kotlin
implementation("io.github.prottay-ray:guardian-spring-boot-starter:1.0.0-SNAPSHOT")
```

In the console, create a service with the name of your application and a credential for the environment. Then set:

```properties
spring.application.name=booking-service
guardian.server-url=https://guardian.example.com
guardian.credential-id=42
```

Two secrets belong in environment variables. Spring reads them without a line in a file:

| Variable | Value |
|---|---|
| `GUARDIAN_CREDENTIAL_SECRET` | The secret of the credential, as the console showed it |
| `GUARDIAN_KEYS_K1` | A key that protects the cookies. Create it with `openssl rand -base64 32` |

**All services of a flow need the same key, and every environment needs its own.** The log shows a fingerprint of it at startup, so you can compare services. [This is how you replace it](docs/operation.md#replace-the-key).

Nothing else is needed: Guardian now checks every request that is a stage of a flow. Start a new flow in the mode `MONITOR`, which the console calls "Monitor". It blocks nothing, and the log says what it would block.

### Pass values on

Inject `FlowContext` to use a value from an earlier request. `Bookings`, `Payments` and the types of the bodies are yours:

```java
import io.github.prottayray.guardian.spring.FlowContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class BookingController {

    private final FlowContext flowContext;
    private final Bookings bookings;
    private final Payments payments;

    BookingController(FlowContext flowContext, Bookings bookings, Payments payments) {
        this.flowContext = flowContext;
        this.bookings = bookings;
        this.payments = payments;
    }

    @PostMapping("/bookings")
    Booking book(@RequestBody NewBooking request) {
        Booking booking = bookings.create(request);
        flowContext.put("bookingId", booking.id());
        return booking;
    }

    @PostMapping("/payments")
    Payment pay(@RequestBody Card card) {
        long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
        return payments.pay(bookingId, card);
    }
}
```

- Values can be text, booleans, numbers, and lists and maps of these. The user cannot read or change them.
- All values together have about 2,500 bytes of room in the cookie, and 16 KB after a stage with server-side storage. `put` throws an exception when a value does not fit, so call it **before** a step that cannot be undone.
- The next request sees a value when this one succeeds: with a status below 400, or as the response check of the stage decides.
- Without a flow, `put` has no effect and `get` returns nothing. The same is true with `guardian.enabled=false`.
- When a flow is not enforced, `put` and `get` never throw an exception. The log has an error instead.
- When a request belongs to several flows and their values differ, `get` fails. `runs()` has the value of each flow.
- Only the thread that handles the request can use it.

### Answer blocked requests

A blocked request never reaches your code. The client receives a problem document (RFC 9457) with one of these codes:

| Code | Status | Meaning |
|---|---|---|
| `FLOW_VIOLATION` | 409 | Wrong order, timing or repetition, or a failed check |
| `FLOW_RUN_NOT_FOUND` | 409 | The user has not started the flow, their run has expired or ended, or it belongs to somebody else |
| `FLOW_RUN_OUTDATED` | 409 | The client sent an older state of its run. With server-side storage, Guardian knows that the run has moved on since then, mostly because this step is already done |
| `FLOW_RUN_BUSY` | 409 | Another request of the same run is being handled |
| `FLOW_BODY_TOO_LARGE` | 413 | The body is larger than `guardian.body.max-request-size`, and a check needs it |
| `FLOW_UNAVAILABLE` | 503 | Guardian cannot check the request at the moment |

Declare a bean to answer in another way. The status is already set:

```java
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GuardianAnswers {

    @Bean
    BlockedRequestHandler blockedRequestHandler() {
        return (request, response, reason) -> response.sendRedirect("/start-again?reason=" + reason);
    }
}
```

#### When the last step comes twice

A customer confirms an order, and the response gets lost. So they send the step again, and Guardian blocks it, because it counts only once. **Do not tell them to start again before you have looked for their order.** Otherwise they order and pay twice:

```java
import io.github.prottayray.guardian.spring.BlockedRequestHandler;
import java.util.Optional;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GuardianAnswers {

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
```

- `Orders` is yours. It must only find orders of this user, because the request was blocked and anybody can send any ID. The principal is null when nobody is signed in.
- `FlowContext` is empty here, so the client has to send what you search for, in the address or in a form.
- **Look for both codes.** `FLOW_RUN_OUTDATED` needs a run that was in the cookie before the step. When the stage before the last one already has server-side storage, the run is deleted at its end, and the answer is `FLOW_RUN_NOT_FOUND`, as for a run that has expired.

The reason in detail is only in the log and the [metrics](docs/operation.md). They name flows and stages, and never contain values of a request.

### Test your application

Your tests need no guardian-server, no keys and no Redis. Add one dependency:

```kotlin
testImplementation("io.github.prottay-ray:guardian-spring-boot-test:1.0.0-SNAPSHOT")
```

**Tests that are not about Guardian** need nothing else. The application starts without flows, and every request passes.

**Tests of a flow** use a file with its published version, such as `src/test/resources/flows/booking.json`. In the console, choose "Export as a file" in the menu of the version, and then "Export". [The flow file](docs/flow-file.md) has an example and all rules. The user of a test can begin in the middle of a flow:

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
- **To walk through a flow,** send one request after the other with the same user.
- **Several services:** the stage in `after` can belong to another service. So the test of one service begins where the one before it stops.
- **Time:** `user.letTimePass(Duration.ofMinutes(31))` tests cooldowns, limits and expiry without waiting. It makes the run of this user older, so tests can run in parallel.
- **Several flows:** list all files in `@GuardianFlows`, and say which one you mean with `user.in("Booking")`. They count as flows of one project.
- **When an assertion fails,** the message says where the run is, and why Guardian refused the last request.

These are the real filter, rules, expressions and encryption, and server-side storage runs the real scripts in memory. All flows are enforced. What the tests do not show is how your application behaves when Redis fails. For lookups, use other values in each test, because tests of one application context share the runs.

A production application cannot use any of this by accident: only the test framework of Spring reads it, and no property switches it on. [Decision 35](docs/decisions.md#35-tests-without-guardian-server) explains the choices.

### Several services in one flow

A cookie belongs to one host name. So the browser must reach **all services of a flow under the same host name**, for example `www.example.com/bookings` and `www.example.com/payments` behind one gateway. Different ports of a host count as the same.

If your services have names such as `bookings.example.com` and `payments.example.com`, set this in all of them:

```properties
guardian.cookie.domain=example.com
```

The cookies then go to every host below `example.com`. **This has a cost:** each of these hosts can also set such a cookie. If somebody controls one of them, they can give a user a run of their own, although they cannot read or change one. So use it only when you trust all hosts of the domain, and prefer one host name.

**Other clients,** such as mobile apps and scripts, have to keep the cookies and send them back, as a browser does.

**On your own computer,** Chrome and Firefox accept the cookies on `http://localhost`. Safari does not. Set `guardian.cookie.secure=false` there, only for development and in all services of the flow.

### One request in several flows

A request can be a stage of several flows, for example when hotels and tours have the same payment page. **Each flow checks it, and one without a run blocks it.** So a user who books a tour would never get past the hotel flow.

Turn on "Share requests with other flows" in the flow settings of **every** flow that has this request, and publish the new versions. Then a flow without a run gives way when another flow of the same project allows the request. That flow has to be in `ENFORCE`, and its run has to be from an earlier request. Without any run, the request is still blocked.

Flows in `MONITOR` never let a request pass for others, so both flows report `would_block` until they are enforced. [How to enforce flows that share a request](docs/operation.md#flows-that-share-a-request) says what to do.

### Choose who keeps a run

Each stage chooses in the console where the run is after it:

| Storage | Where the run is | What is certain |
|---|---|---|
| **Client-side** | The client of the user keeps it, encrypted in a cookie. Your services store nothing | Nobody can skip a stage, or read, forge or change the run. But a client can send an older state again, so a stage can be repeated |
| **Server-side** | A store of your services keeps it, which all services of the flow share. The client only has a reference | Also: this stage and the next one count exactly once in a run. A last stage can use it too, and then only a marker is stored that the run has ended |

The store is a Redis of yours, not guardian-server. Add the library for it and its address. Spring Boot knows the version:

```kotlin
implementation("io.lettuce:lettuce-core")
```

```properties
guardian.redis.host=redis.example.com
```

What your application gets:

| | Libraries that the starter brings | Added to an application with Spring Boot |
|---|---|---|
| Only client-side storage | `guardian-core`, Nimbus JOSE JWT, and `jackson-core` and SLF4J, which it usually has already | About 9 MB |
| Also server-side storage | The same, and Lettuce with Netty and Reactor, which you add yourself | About 7 to 8 MB more, unless it has them already |

Most of the first 9 MB is `guardian-core` with 7.9 MB. It contains the language of the expressions under package names of its own, so that it [never clashes with your libraries](docs/decisions.md#2-libraries-in-the-core).

**Read [Server-side storage](docs/redis.md) before you use it in production.** It says how to set up this Redis so that it does not forget, which rights it needs, and how a webhook finds its run.

### Let a run belong to its user

Without more settings, a run belongs to everybody who has its cookie, so a stolen cookie works for somebody else. When your users sign in with Spring Security, one property changes that:

```properties
guardian.run.owner=authenticated-user
```

[Let a run belong to its user](docs/users.md) has the rules, and the way without Spring Security.

### See what Guardian does

With the actuator of Spring Boot, Guardian adds its metrics and health to those of your application. **Before you change a flow from `MONITOR` to `ENFORCE`,** look at `guardian_requests_total` with the result `would_block`. These requests would fail. After the change, users whose run broke a rule before have to start the flow again. All others go on without noticing. [What happens when the mode changes](docs/operation.md#change-the-mode-of-a-flow) says more.

[Run Guardian in production](docs/operation.md) lists all metrics and useful alerts, and says how your application can react to a refused request.

### What to know about your application

- **A run ends at the latest 30 days after it started,** whatever its stages say. The same is true for the values in its context. What you need for longer belongs in the database of your application.
- **Endless responses.** Guardian holds a response back until it is complete or larger than the limit, because cookies come before the body. `text/event-stream` and `application/x-ndjson` are sent at once, and the stage then counts as done when they begin.
- **What expressions see** is what Spring gives to your handler. A request whose path has `..` is blocked when it could be a stage. If your application reads paths or JSON names without regard to case, or accepts several names for one field, the expressions have to consider this too.
- **Order of filters.** Guardian runs after Spring Security, at the order -50.
- **Proxies, CORS, a servlet path, native images and more:** [Applications of every kind](docs/applications.md) says what works, and what you have to do.
- **Repeated requests.** With client-side storage, a client can send an older state again and so repeat a stage. It cannot skip one. [Server-side storage](docs/redis.md) prevents this.
- **Let every request matcher begin with the method and the path,** such as `request.method == 'POST' && request.path.startsWith('/bookings/')`. Guardian then rules out most of them [without running the expression](docs/operation.md#what-it-costs).

## Properties

| Property | Default | Purpose |
|---|---|---|
| `guardian.server-url` | required | Base URL of guardian-server |
| `guardian.credential-id` | required | ID of the credential for this service and environment |
| `guardian.credential-secret` | required | Its secret. Keep it out of files in version control |
| `guardian.keys.<id>` | required | A key of 32 random bytes in Base64. The ID can have letters, digits, `_` and `-`, such as `k1` |
| `guardian.active-key-id` | the only key | The key for new cookies, while there is more than one. [Decision 21](docs/decisions.md#21-shared-keys) says how to change keys |
| `guardian.service-name` | `spring.application.name` | Name of this service in the console |
| `guardian.audience-id` | none | Separates teams that share an environment. Production ignores it |
| `guardian.instance-id` | host name and a random suffix | Name of this instance in the logs of guardian-server |
| `guardian.enabled` | `true` | `false` switches Guardian off. The other properties are then not needed |
| `guardian.monitored-flows` | none | IDs of flows that this application never enforces, such as `12,15`. [For an emergency](docs/operation.md#a-flow-blocks-requests-that-it-should-not) |
| `guardian.run.owner` | none | `authenticated-user` lets a run belong to the user of Spring Security, see [users.md](docs/users.md) |
| `guardian.cookie.domain` | none | Shares the cookies between the hosts of a domain, see [above](#several-services-in-one-flow) |
| `guardian.cookie.secure` | `true` | `false` allows cookies over plain HTTP. Use it only for development |
| `guardian.cookie.max-total-size` | `4KB` | How large all cookies of Guardian can be together |
| `guardian.cookie.max-request-headers-size` | `7KB` | How large the headers of a request can get through a cookie of Guardian. Keep it below the limit of the web server |
| `guardian.body.max-request-size` | `256KB` | The largest request body that an expression can read |
| `guardian.body.max-response-size` | `256KB` | How much of a response is held back until it is clear whether the stage is done |
| `guardian.redis.url` | none | Address of the Redis for runs, such as `rediss://user:password@redis.example.com:6379`. `rediss` uses TLS. It replaces the properties below up to `sentinel` |
| `guardian.redis.host`, `.port`, `.database` | none, `6379`, `0` | The address in parts |
| `guardian.redis.username`, `.password` | none | For `host` and `sentinel` |
| `guardian.redis.sentinel.master`, `.nodes` | none | Name of the master, and the Sentinels as `host:port` |
| `guardian.redis.sentinel.username`, `.password` | none | When the Sentinels need them |
| `guardian.redis.ssl.enabled` | `false`, `true` with a bundle | Uses TLS |
| `guardian.redis.ssl.bundle` | none | An [SSL bundle](https://docs.spring.io/spring-boot/reference/features/ssl.html) with your own certificates |
| `guardian.redis.connect-timeout` | `1s` | How long to wait for a connection. No request waits for it |
| `guardian.redis.timeout` | `200ms` | How long a request waits for one answer |
| `guardian.redis.max-context-size` | `16KB` | How large the values of a run can be in Redis |
| `guardian.configuration.file` | none | Where to save the last flows, so that the application can start while guardian-server is down or refuses the credential. They are also saved in the Redis of Guardian, if there is one, and the newest copy counts |
| `guardian.configuration.required` | `true` | `false` lets the application start without flows. Its requests are **not checked** until they can be loaded, so use it only for development |
| `guardian.configuration.refresh-interval` | `30s` | How often to ask for changes, from `1s` to `30s` |
| `guardian.configuration.request-timeout` | `5s` | How long to wait for a complete answer |
| `guardian.configuration.startup-timeout` | `30s` | How long to try again at startup when guardian-server cannot be reached. With saved flows, 10 seconds at most |

## When something goes wrong

| Situation | What happens |
|---|---|
| guardian-server cannot be reached at startup | The application tries again for about 10 seconds. Then it uses the flows that it saved last, and an error in the log says how old they are and what to do. They are in `guardian.configuration.file` and in the Redis of Guardian, and the newest ones count. The log names their environment. With neither, it tries until `startup-timeout`, and does not start. The error says what was missing, for example that the file does not exist yet |
| A new version adds a stage while users are in the middle of the flow | Their runs keep the old version, and its stages still work. The new stage is blocked for them with `FLOW_RUN_NOT_FOUND`, because their run cannot contain it |
| guardian-server refuses the credential at startup, or its answer cannot be used | The application uses the saved flows at once, with the same error in the log. Changes in the console do not reach it until this is solved. Without saved flows, it does not start |
| A new instance gets a request of a run with an older version | It loads older versions in the background, up to 10 seconds after the start. Until then, an enforced flow answers such a request with 503, and Guardian loads the version at once |
| A later refresh fails, for any reason | The last flows stay in use without a time limit. The log has one warning, and a message when it works again. When guardian-server is only too busy for the first refresh after the start, there is no warning |
| A version of a flow cannot be used, for example because it needs a newer SDK | Only this flow is affected. New runs go on with an older version, also after a restart, and the log has an error with the reason |
| **No version of a flow can be used** | **An enforced flow answers the requests for its stages with 503,** because it cannot check them. In `MONITOR` they pass and are reported. The log has an error with the reason. **Set an alert for `guardian_unusable_versions > 0`** ([more alerts](docs/operation.md#when-a-version-cannot-be-used)) |
| Not even the request matchers of such a version can be read | **Its requests pass unchecked, also in `ENFORCE`,** because Guardian cannot know which requests they are, and must not take your application down. The error in the log says so, and the metric has the label `effect="unprotected"` |
| The setting of a flow cannot be read, because it needs a newer SDK | This flow goes on with its last setting, and all others get their changes. Without a last setting, nothing enforces it here. The log has an error, and the metric `guardian_unreadable_settings` is 1 |
| The cookies of a user would get so large that the web server refuses the next request | Guardian removes the cookies of other flows, or does not set the new one. The user has to start these flows again, and the log says why |
| A flow needs server-side storage, but the application has none | Enforced flows answer the stages that need it with 503. The log has an error that names them and the missing properties |
| Redis is down, slow or full | Only the stages that need it are affected: enforced flows answer them with 503. After 5 failures in a row, Guardian asks only every 5 seconds, so requests do not wait. Everything else keeps its speed |
| Redis fails while your code runs | The user gets your response. The stage does not count, and the log has an error. The user can repeat it |
| A lookup finds more than one run, or the values that make a run findable cannot be read | The request is treated as if it had no run. The log says why |
| Redis restarts without its data | The users have to start their flows again |
| A `RunOwnerProvider` throws an exception or returns null | An enforced flow answers 503. All others let the request pass. The log names the provider and the type of the exception, but not its message, because that could contain the user |
| Guardian itself has a defect | An enforced flow answers 503. All others let the request pass. The log has an error |

**A flow blocks requests that it should not, and nobody can change it in the console?** Set `guardian.monitored-flows` to its ID and restart. [This says how](docs/operation.md#a-flow-blocks-requests-that-it-should-not).

## Not in version 1

WebFlux (an application that uses it does not start with Guardian, and says why), stages that are not HTTP requests, parallel branches that wait for each other, Redis Cluster, several cookies, API keys, and a guarantee that business logic runs exactly once.

## Contributing and security

[CONTRIBUTING.md](CONTRIBUTING.md) explains the structure, the checks and the conventions. [SECURITY.md](SECURITY.md) says how to report a vulnerability, and [CHANGELOG.md](CHANGELOG.md) lists what changed.

## License

[Apache License 2.0](LICENSE)
