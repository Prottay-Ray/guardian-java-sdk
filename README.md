# guardian-java-sdk

The Java SDK for Guardian. It runs inside your backend services and makes sure that requests follow the flows you defined, such as *create booking → pay → confirm*. It also carries values, such as a booking ID, from one request to the next.

> **Status, 25 December 2026: flows work, with both kinds of storage and with webhooks.** Steps 1 to 5 of the [order of work](#order-of-work) are built, and of step 6 the metrics, health and events. The SDK is not released. [docs/decisions.md](docs/decisions.md) explains the choices behind the SDK.

## Use it

The SDK needs Java 17 or later, and a Servlet application with Spring Boot 3.5 or 4. We recommend Spring Boot 4, because 3.5 [no longer gets free security updates](SECURITY.md).

It is not published yet, so install it into your local Maven repository first:

```bash
./gradlew publishToMavenLocal
```

Add the starter. It is the only dependency you need, unless a flow uses [Redis](#use-redis).

```kotlin
implementation("io.github.prottayray:guardian-spring-boot-starter:1.0.0-SNAPSHOT")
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

**All services of a flow need the same key, and every environment needs its own.** The log shows a fingerprint of it at startup, so you can compare services.

Nothing else is needed: Guardian now checks every request that is a stage of a flow. Start a new flow in the mode `MONITOR`. It blocks nothing, and the log says what it would block.

### Pass values on

Inject `FlowContext` to use a value from an earlier request:

```java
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
```

- Values can be text, booleans, numbers, and lists and maps of these. The user cannot read or change them.
- All values together have about 2,500 bytes of room in the cookie, and 16 KB after a stage with `SERVER` storage. `put` throws an exception when a value does not fit, so call it **before** a step that cannot be undone.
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
| `FLOW_RUN_NOT_FOUND` | 409 | The user has not started the flow, it has expired, or it belongs to somebody else |
| `FLOW_RUN_BUSY` | 409 | Another request of the same run is being handled |
| `FLOW_BODY_TOO_LARGE` | 413 | The body is larger than `guardian.body.max-request-size`, and a check needs it |
| `FLOW_UNAVAILABLE` | 503 | Guardian cannot check the request at the moment |

Declare a bean to answer in another way. The status is already set:

```java
@Bean
BlockedRequestHandler blockedRequestHandler() {
    return (request, response, reason) -> response.sendRedirect("/start-again?reason=" + reason);
}
```

The reason in detail is only in the log and the [metrics](#see-what-guardian-does). They name flows and stages, and never contain values of a request.

### Test your application

Your tests need no guardian-server, no keys and no Redis. Add one dependency:

```kotlin
testImplementation("io.github.prottayray:guardian-spring-boot-test:1.0.0-SNAPSHOT")
```

**Tests that are not about Guardian** need nothing else. The application starts without flows, and every request passes.

**Tests of a flow** use a file with its published version, such as `src/test/resources/flows/booking.json`. [The flow file](docs/flow-file.md) has an example and all rules. The user of a test can begin in the middle of a flow:

```java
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
- **Several flows:** list all files in `@GuardianFlows`, and say which one you mean with `user.in("Booking")`.
- **When an assertion fails,** the message says where the run is, and why Guardian refused the last request.

These are the real filter, rules, expressions and encryption, and `SERVER` storage runs the real scripts in memory. All flows are enforced. What the tests do not show is how your application behaves when Redis fails. For lookups, use other values in each test, because tests of one application context share the runs.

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

### Use Redis

Only stages with `SERVER` storage need Redis. **All services of a flow need the same one.** Add its client. Spring Boot knows the version:

```kotlin
implementation("io.lettuce:lettuce-core")
```

With Spring Boot 3.5, also raise [the versions of two libraries](SECURITY.md#what-to-know-when-using-the-sdk) that Lettuce brings along.

```properties
guardian.redis.host=redis.example.com
guardian.redis.username=guardian
guardian.redis.ssl.enabled=true
```

The password belongs in the environment variable `GUARDIAN_REDIS_PASSWORD`. Guardian never uses the Redis of `spring.data.redis`.

**Set up this Redis so that it does not forget.** Otherwise a stage can count twice after a restart:

- `maxmemory-policy noeviction`. When it is full, new requests are blocked, but no run gets lost
- Persistence (`appendonly yes`) and a replica
- Redis 6.2 or later. Redis with Sentinel works, Redis Cluster does not

Guardian encrypts what it stores. Its user needs only these rights:

```text
ACL SETUSER guardian on >password resetkeys ~guardian:* -@all +evalsha +eval +get +set +del +hset +hget +hmget +pttl +pexpire +pexpireat +zadd +zrem +zremrangebyscore +zrangebyscore +time +ping
```

Add `+select` for another database than 0. Lettuce also tells Redis its name and version. When this is not allowed, everything still works, and `+client|setinfo` avoids the entries in the `ACL LOG` of Redis 7.2 and later.

**What `SERVER` promises, and what it does not:**

- A stage counts exactly once in a run when the stage itself, or every stage before it, uses `SERVER`. Of two requests at the same time, one gets `FLOW_RUN_BUSY`.
- A new run can do the stage again. So can a request after a crash between your code and saving the run. When you call external systems, such as a payment provider, keep using idempotency keys.
- Values that the user must not go back to, such as a price, belong in a stage with `SERVER`. The same is true for limits that must hold, for example how often a code can be tried.
- When only one of two branches may be taken, the stage before them uses `SERVER`.
- After the last payment, stay in `SERVER`. When the browser loses one response while a run moves back to the cookie, the run is lost.

### Let a webhook find its run

A payment provider has no cookie of your user. A **lookup** finds the run by a value that both sides know, such as the ID of the payment. It needs two stages with `SERVER` storage:

| Stage | Setting in the console | Example |
|---|---|---|
| *Pay*, a request of the browser | Index parameters. They read the `context` | `{"payment": [context.paymentId]}` |
| *Payment result*, the webhook | `IDENTIFIER_ONLY` and lookup parameters. They read the `request` | `{"payment": [request.body.paymentId]}` |

The handler of *Pay* puts the ID into the context, with `flowContext.put("paymentId", payment.id())`. After the webhook, the browser goes on with the cookie that it already has. The webhook never gets one.

**Anybody can send a request to the address of a webhook,** so:

- **Check the signature of the provider before Guardian,** in Spring Security or in a filter with an order below -50. A lookup only says which run is meant, not who is calling.
- **Index only values that your application created or got from the provider.** If you copy an ID from a request without checking it, somebody can bind the payment of another user to their own run.
- **Use a value that is new for every run and hard to guess,** such as the ID of a payment. When two runs have the same value, a lookup finds neither, and the log says so. A booking ID is not enough, because a user can start again with the same booking.

A caller that guesses gets the same answer whether the value exists or not: 409 with `FLOW_RUN_NOT_FOUND`. A webhook that is faster than the response of *Pay* gets it too. Payment providers send it again.

The number `5` does not match the text `"5"`. Convert it in the expression, for example with `string(context.paymentId)`. [Decision 30](docs/decisions.md#30-lookups) has all rules.

**When a payment page sends the user back with a `POST`,** the browser leaves out the cookie. The same lookup helps there, with `COOKIE_OR_IDENTIFIER` or `IDENTIFIER_ONLY`.

### Let a run belong to its user

Without more settings, a run belongs to everybody who has its cookie. So a stolen cookie of one user works for another. When your users sign in, let their runs belong to them. **With Spring Security,** one property is enough:

```properties
guardian.run.owner=authenticated-user
```

**For everything else,** declare a bean instead of setting the property:

```java
@Bean
RunOwnerProvider runOwnerProvider() {
    return request -> Optional.ofNullable((String) request.getAttribute("userId"));
}
```

- **A run takes the first user whose stage is done,** and never changes it. A flow can start before the user signs in. Until then, its run belongs to nobody, so start it after signing in when you can.
- **Everybody else gets the same answer as without a run:** `FLOW_RUN_NOT_FOUND`. This includes the user after signing out, until they sign in again. The log and the metrics have the reason `owner`, but never the name.
- **In `MONITOR`,** the request of somebody else passes, but `FlowContext` is empty for it.
- **All services of a flow need the same setting and the same names.** One service without it lets everybody use the runs, and its log warns about that. If a user is `anna` in the session of one service and `4711` in the token of another, their run is not found. Then use a `RunOwnerProvider` that returns the same ID everywhere. You need one too when two identity providers can give the same name to different people.
- **Webhooks have no user,** and a lookup without one is allowed. A lookup never gives a run to anybody. If your webhook signs in, for example with a password of the provider, it counts as another user. Then use a `RunOwnerProvider` that returns nothing for it.
- **A path that Spring Security ignores has no user,** for example with `web.ignoring()`. Do not use such paths as stages of a flow whose users sign in.
- **To turn it on,** first update all services to a version of the SDK that knows it, and then set it. Runs from before belong to nobody until their next stage, so no user is thrown out.

The application does not start when `authenticated-user` cannot work, for example because the filter of Spring Security comes after the one of Guardian. [Decision 23](docs/decisions.md#23-who-a-run-belongs-to) has all rules.

### See what Guardian does

With the actuator of Spring Boot, Guardian adds its metrics and health to those of your application. There is nothing to set up, and without the actuator nothing is missing.

| Question | Metric |
|---|---|
| How many requests does a flow let through, block, or would it block, and why? | `guardian_requests_total`, with the result `allowed`, `blocked`, `would_block` in `MONITOR`, or `not_checked` in `DISABLED` |
| Do stages succeed, and are their runs saved? | `guardian_stages_total`, with the result `done`, `not_done` when the application failed, or `not_saved` |
| How much time does Guardian add? | `guardian_overhead_seconds`, with the step `match` for requests of no flow, `check` before your code and `save` after it. The time of your code is not in it, nor the time that a client takes to send the body |
| Does Redis answer, and how fast? | `guardian_redis_calls_seconds`, with the result `succeeded` or `failed` |
| Can Guardian use Redis? | `guardian_redis_available` is 1. `guardian_redis_paused` is 1 from the fifth failure in a row until Redis answers a request again |
| How old are the flows? | `guardian_configuration_age_seconds`. It is infinite when there are none. After a start from saved flows, it counts from when they were saved |
| Does refreshing work? | `guardian_configuration_refreshes_total`, with the result `succeeded` or `failed` and a reason such as `unreachable` or `rejected` |
| Which versions cannot be used? | `guardian_unusable_versions` has the value 1 for each |
| Did a `FlowRefusalListener` miss something? | `guardian_refusals_dropped_total` |

These are the names in Prometheus. In Micrometer, they have dots, such as `guardian.requests`. Flows are in the labels `flow` and `flow_id`, and stages in `stage`. No label contains a value of a request, a user or a run.

The label `reason` of `guardian_requests_total`:

| Reason | What was wrong |
|---|---|
| `no_run` | The user has not started the flow, or the run has expired |
| `owner` | The run belongs to another user, or to a user while nobody is signed in |
| `order`, `repetition` | The stage cannot come now, or not this often |
| `too_early`, `too_late` | The time since the stage before |
| `request_check` | The request check failed |
| `matcher` | A request matcher failed, so nobody knows which stage it is |
| `body_too_large` | An expression needs a body that is larger than `guardian.body.max-request-size` |
| `busy` | Another request of the same run is being handled |
| `unavailable` | Guardian cannot check the request, for example because Redis does not answer |

**Before you change a flow from `MONITOR` to `ENFORCE`,** look at `would_block`. These requests would fail. Alerts that are worth having:

```text
guardian_configuration_age_seconds > 600
guardian_redis_available == 0
guardian_unusable_versions > 0
increase(guardian_stages_total{result="not_saved"}[10m]) > 0
```

For percentiles, set `management.metrics.distribution.percentiles-histogram.guardian.overhead=true`.

**Health.** `/actuator/health` has a part `guardian`. It is `UP`, or `UNKNOWN` when something needs attention, and its details say what. It is never `DOWN`, because Guardian must not take your application out of service. `management.health.guardian.enabled=false` removes it.

**The log** has every reason for which requests are refused. When there are many, it has the first 5 of each kind in a minute, and then their number. The same holds for warnings and errors that requests cause, so nobody can fill your disk with requests.

**To react in your application,** for example to alert somebody, declare a bean:

```java
@Bean
FlowRefusalListener alertOnRefusals() {
    return refusal -> {
        if (refusal.blocked()) {
            alerts.send(refusal.flowName() + ": " + refusal.reason());
        }
    };
}
```

It runs in a thread of its own, so it can neither delay nor break a request. Never tell the client the reason: it can show somebody who guesses that a value exists. When a listener is so slow that 1,000 refusals wait for it, it does not hear about more.

### Properties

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
| `guardian.run.owner` | none | `authenticated-user` lets a run belong to the user of Spring Security, see [above](#let-a-run-belong-to-its-user) |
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
| `guardian.configuration.file` | none | Where to save the last flows, so that the application can start while guardian-server is down. Without it, they are saved in the Redis of Guardian, if there is one |
| `guardian.configuration.required` | `true` | `false` lets the application start without flows. Its requests are **not checked** until they can be loaded, so use it only for development |
| `guardian.configuration.refresh-interval` | `30s` | How often to ask for changes, from `1s` to `30s` |
| `guardian.configuration.request-timeout` | `5s` | How long to wait for a complete answer |
| `guardian.configuration.startup-timeout` | `30s` | How long to try again at startup when guardian-server cannot be reached |

### When something goes wrong

| Situation | What happens |
|---|---|
| guardian-server cannot be reached at startup | The application tries again until `startup-timeout`. Then it uses the flows that it saved last, with a warning that says how old they are. They are in `guardian.configuration.file`, or in the Redis of Guardian without this property. With neither, it does not start |
| A new version adds a stage while users are in the middle of the flow | Their runs keep the old version, and its stages still work. The new stage is blocked for them with `FLOW_RUN_NOT_FOUND`, because their run cannot contain it |
| guardian-server rejects the credential at startup | The application does not start, also when there are saved flows |
| A new instance gets a request of a run with an older version | It loads older versions in the background, up to 10 seconds after the start. Until then, an enforced flow answers such a request with 503, and Guardian loads the version at once |
| A later refresh fails, for any reason | The last flows stay in use without a time limit. The log has one warning, and a message when it works again |
| One version of a flow cannot be used | Only this flow is affected. New runs use the version before it, and the log has an error with the reason |
| The cookies of a user would get so large that the web server refuses the next request | Guardian removes the cookies of other flows, or does not set the new one. The user has to start these flows again, and the log says why |
| A flow needs Redis, but the application has none for Guardian | Enforced flows answer the stages that need it with 503. The log has an error that names them and the missing properties |
| Redis is down, slow or full | Only the stages that need it are affected: enforced flows answer them with 503. After 5 failures in a row, Guardian asks only every 5 seconds, so requests do not wait. Everything else keeps its speed |
| Redis fails while your code runs | The user gets your response. The stage does not count, and the log has an error. The user can repeat it |
| A lookup finds more than one run, or index parameters fail | The request is treated as if it had no run. The log says why |
| Redis restarts without its data | The users have to start their flows again |
| A `RunOwnerProvider` throws an exception or returns null | An enforced flow answers 503. All others let the request pass. The log names the provider and the type of the exception, but not its message, because that could contain the user |
| Guardian itself has a defect | An enforced flow answers 503. All others let the request pass. The log has an error |

### What it costs

The time that Guardian adds to a request, with 50 flows of 15 stages in one service and 20 versions of each flow:

| Request | Median | 99% are faster than |
|---|---|---|
| Belongs to no flow | 0.08 ms | 0.1 ms |
| A stage with `CLIENT` storage | 0.14 ms | 0.3 ms |
| A stage with `SERVER` storage, Redis on the same computer | 0.64 ms | 1.2 ms |
| A stage that finds its run with a lookup, Redis on the same computer | 0.97 ms | 2.1 ms |

Measured with `./gradlew measureRequests` on an Apple M1 Pro with Java 17, while other programs were running. Counting the metrics is included, and makes no difference that can be measured.

Most of the time with Redis is waiting for it: a stage with `SERVER` storage asks it twice, and one with a lookup three times. When your Redis is further away, add this many round trips.

**The slowest 1% depends on what else the computer does.** Earlier measurements had up to 8 ms for lookups. This did not happen again on a computer that was less busy, so its cause is not proven, but this is what we know:

- Three other programs that each keep a core busy raise the slowest 1% of a plain `PING`, without Guardian, from 0.24 to 0.9 ms. Those of `SERVER` stages and of lookups both rise to about 2.4 ms, and the medians stay the same.
- It is not the script of the lookup. Its slowest 1% takes as long as that of the other scripts, 0.4 ms, and the few slow requests waited in any of them.
- It is not the garbage collector. It needs about 10 ms for 2,000 lookups together.

The flows themselves need little memory:

| 50 flows with 20 versions of 15 stages | Memory |
|---|---|
| All versions have the same expressions | 13 MB |
| Each version changes the expressions of one stage | 22 MB |
| Each version changes all expressions | 151 MB |

Measured with `./gradlew measureMemory` and Java 17. Guardian only keeps versions that a run can still have, at most 31 days after they were replaced.

**Let every request matcher begin with the method and the path,** such as `request.method == 'POST' && request.path.startsWith('/bookings/')`. Guardian then rules out most of them without running the expression. It understands `==`, `startsWith` and `endsWith` with a fixed text, joined with `&&` and `||`. Any other matcher, for example with `matches`, costs about 0.002 ms for every request of the application.

### What to know about your application

- **A run ends at the latest 30 days after it started,** whatever its stages say. The same is true for the values in its context. What you need for longer belongs in the database of your application.
- **Endless responses.** Guardian holds a response back until it is complete or larger than the limit, because cookies come before the body. Server-sent events are sent at once, and the stage then counts as done when they begin.
- **What expressions see** is what Spring gives to your handler. If your application reads paths or JSON names without regard to case, or accepts several names for one field, the expressions have to consider this too.
- **Order of filters.** Guardian runs after Spring Security, at the order -50.
- **Repeated requests.** With `CLIENT` storage, a browser can send an old cookie again and so repeat a stage. It cannot skip one. [`SERVER` storage](#use-redis) prevents this.

## How Guardian fits together

| Part | Job | State |
|---|---|---|
| [guardian-server](https://github.com/Prottay-Ray/guardian-server) | Stores flows, versions, services and credentials, and delivers the configuration to SDKs | Built |
| [guardian-console](https://github.com/Prottay-Ray/guardian-console) | Where people build and publish flows | Built |
| **guardian-java-sdk** | Checks real requests against the published flows | In progress |

The SDK loads its configuration in the background. It never calls guardian-server while it handles a request.

The state of a run is in an encrypted cookie or in Redis. Each stage chooses:

| Storage | Where the run is after the stage | What is certain |
|---|---|---|
| `CLIENT` | Only in the cookie. Redis is not used, not even for a lock | Nobody can skip a stage, or read, forge or change the run. But a browser can send an older cookie again, so a stage can be repeated |
| `SERVER` | In a Redis that all services of the flow share. The cookie only refers to it | Also: a stage counts exactly once in a run |

A stage counts once when the run is in Redis before or after it. **An application whose flows only use `CLIENT` needs no Redis.** Otherwise, use one that is separate from the Redis of guardian-server and of the application. [Decision 27](docs/decisions.md#27-old-cookies) says what to watch out for with old cookies.

## Words

| Word | Meaning |
|---|---|
| Flow | A sequence of requests, possibly across several services |
| Version | One state of a flow. A finalized version never changes. Publishing chooses the version for new runs in one environment. |
| Stage | One request within a flow. It belongs to one service. |
| Connector | Says which stage may follow another |
| Environment | Development, Production, or one of the staging environments. The credential decides which one a service is in. |
| Audience | An optional ID that separates teams sharing one environment, such as `team-a` |
| Setting | What a flow does in an environment, or for some audiences in it: the version for new runs, the enforcement mode, and on or off |
| Run | One user's way through a flow. It keeps the version it started with. |
| Context | Values that the application stores in a run |
| Storage policy | Says where the run is after a stage: `CLIENT` or `SERVER` |

## What happens to a request

1. Find the stages of this service whose `requestMatcher` matches. Without a match, the request continues untouched and without Redis.
2. Find the run: start a new one, read it from the cookie of the flow, or look it up in Redis by values in the request.
3. Check the order, timing, repetition and `requestValidator`. When the run is in Redis before or after this stage, lock it first.
4. Run the application code once. It can read and write the context.
5. Check the response, store the new state in Redis or in the cookie, and send the response.

## What the SDK can rely on

guardian-server is the reference for this contract. Its README describes the signature, and `src/test/resources/hmac-vectors.json` in its repository has test vectors.

### Loading the configuration

Settings and versions are separate, because a version never changes. [Decision 4](docs/decisions.md#4-outdated-or-broken-configuration) says when the SDK loads what.

An application sets its audience with `guardian.audience-id`. It is optional, and Production ignores it. A flow that spans several services needs an instance of each with the same audience.

**`GET /sdk/v1/flows`** returns what every flow does for the caller now, which is its whole environment or its audience.

```text
contractVersion   "1"
snapshotId        also the ETag
deliveredAt       time of the server. Not part of the snapshotId
environment       id, name, type DEVELOPMENT | STAGING | PRODUCTION
audienceId        null when the request had none
flows[]
  id, name, enabled
  enforcementMode     DISABLED | MONITOR | ENFORCE
  publishedVersionId  for new runs from effectiveAt on
  effectiveAt
  previousVersionId   for new runs until then. Null when there was none
  versionIds[]        all versions that a run can still have, newest first
```

- Send the ETag as `If-None-Match`, but only when all versions in `versionIds` are loaded. 304 means that nothing changed.
- `versionIds` only has versions with a stage in the calling service. `publishedVersionId` and `previousVersionId` can be missing there for that reason.
- A new mode applies at once, also to runs in progress.
- A flow that is switched off is still delivered, with `enabled` set to `false`. A flow without a setting for the caller is not delivered.

**`GET /sdk/v1/flow-versions?ids=42,41`** returns up to 100 versions, in any order. It leaves out a version that is not in the settings any more. Load the settings again when this happens.

```text
items[]
  flowVersionId, flowId, version
  contextPropagationEnabled
  stages[]        all stages, also those of other services
    id, stageKey, serviceId, serviceName, name, type
    storagePolicy        CLIENT | SERVER, for the whole run. Null on the last stages
    ttlMs                null on the last stages
    contextWhitelist     null keeps everything, [] keeps nothing
    identifier    requestMatcher, resolutionPolicy, lookupParams, indexParams
    validator     delayMinMs, delayMaxMs, repeatMin, repeatMax,
                  requestValidator, responseValidator
  connectors[]    fromStageId, toStageId
```

- `delayMaxMs` and `repeatMax` are null when there is no maximum.

Rejected requests are answered with `application/problem+json` and a stable `code`.

### Signing in

An administrator creates a credential for a service and an environment in the console, and receives a credential ID and a secret. The secret is shown once. It is Base64URL without padding, and 32 bytes long after decoding.

- 401 `SDK_AUTHENTICATION_FAILED` covers every reason, from a wrong signature to an inactive service or an address outside its allowed networks. The reason is only in the server's log.
- `X-Audience-ID` is optional and part of the signature. Without it, the last line of the signed text is empty.
- The clock may differ by up to 5 minutes. Every request needs a new nonce.
- During a rotation, the old and the new secret both work for a grace period.

### Expressions

Expressions are in [CEL](https://cel.dev). The server checks them with `dev.cel:cel` 0.16.0, the standard functions and the standard macros. The SDK has to use the same setup, otherwise a published flow might not work.

| Expression | Can read | Returns |
|---|---|---|
| `requestMatcher` | `request` | Boolean |
| `lookupParams` | `request` | Groups of values |
| `indexParams` | `context` | Groups of values |
| `requestValidator` | `request`, `context` | Boolean |
| `responseValidator` | `request`, `response`, `context` | Boolean |

All three variables are maps from text to any value. An expression has at most 4,096 characters.

### What the server has already checked

A published version has exactly one first stage and at least one last stage, and every stage lies on a path between them. Only the first stage uses `INITIALIZE`. A stage may repeat exactly when it has a connector to itself. Expressions compile and have the right type.

Expressions that can never work are rejected too: unknown fields such as `request.route`, a comparison with `HEAD` or with a path that ends in a slash, and any use of the context in a version that does not propagate it.

The server only *warns* about two stages with the same matcher, about groups it cannot compare, and about a matcher that tests neither the method nor the path. The SDK must handle all of them.

## Modules

| Module | Contains | Still to come |
|---|---|---|
| `guardian-core` | Configuration, expressions, flow rules, runs in the cookie and in Redis, lookups, and the owner of a run. No Spring and no Servlet API | |
| `guardian-spring-boot-starter` | Properties, auto-configuration, the request filter, `FlowContext`, the connection to Redis, metrics and health | |
| `guardian-spring-boot-test` | Tests of applications, with flows from a file and Redis in memory | |

## Order of work

Each step ends in something that works and is tested. [docs/decisions.md](docs/decisions.md) says which decisions each step needs.

1. **Configuration (built):** Gradle modules and checks, signed loading, refresh, compiled expressions.
2. **Flow rules (built):** stages, order, timing, repetition and modes, in memory and without Spring.
3. **Requests with the cookie (built):** the filter, `CLIENT` storage in the encrypted cookie, keys, `FlowContext`, and a saved configuration in a file. All of it without Redis.
4. **Requests with Redis (built):** `SERVER` storage, locks, changing between both storages, protection against old cookies, and behaviour when Redis is slow or down.
5. **Lookups (built):** requests without a cookie, such as webhooks, find their run by a value in Redis.
6. **Operation:** metrics, health and events (built), failure tests and user documentation.
7. **Owner of a run (built):** optional, so that a run belongs to a signed-in user.
8. **Proof:** two sample services that share one flow, against a real guardian-server.

## Not in version 1

WebFlux, stages that are not HTTP requests, parallel branches that wait for each other, Redis Cluster, several cookies, API keys, and a guarantee that business logic runs exactly once.

## Contributing and security

[CONTRIBUTING.md](CONTRIBUTING.md) explains the structure, the checks and the conventions. [SECURITY.md](SECURITY.md) says how to report a vulnerability, and [CHANGELOG.md](CHANGELOG.md) lists what changed.

## License

[Apache License 2.0](LICENSE)
