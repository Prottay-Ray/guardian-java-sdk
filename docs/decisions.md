# Decisions for the Java SDK

These are the choices that the specification leaves open or that the server and console have changed since. Each has a recommendation, but **nothing here is agreed until its status says so**.

| Status | Meaning |
|---|---|
| Proposed | Waiting for review. Do not write code that depends on it. |
| Accepted | Agreed. The code must follow it. |
| Changed | Agreed, but differently from the first recommendation. The text says what was agreed. |

## Overview

| # | Question | Recommendation | Needed for | Status |
|---|---|---|---|---|
| [1](#1-supported-platforms) | Which Java and Spring Boot versions? | Java 17, Spring Boot 3 and 4 | Step 1 | Accepted |
| [2](#2-libraries-in-the-core) | Which libraries may the core bring along? | As few as possible | Step 1 | Proposed |
| [3](#3-startup-without-a-configuration) | What if no configuration can be loaded at startup? | The application does not start | Step 1 | Proposed |
| [4](#4-outdated-or-broken-configuration) | What if a later refresh fails? | Keep the last valid one and report it | Step 1 | Proposed |
| [5](#5-new-versions-across-services) | When may new runs use a newly published version? | After every service had time to load it | Step 1 | Proposed |
| [6](#6-values-in-expressions) | What exactly do expressions see? | Fixed rules, listed below | Step 2 | Proposed |
| [7](#7-expression-errors) | What if an expression fails? | Never counts as a match or a pass | Step 2 | Proposed |
| [8](#8-monitor-and-context-only-modes) | How do runs move when nothing is enforced? | They follow what really happened | Step 2 | Proposed |
| [9](#9-when-a-stage-counts-as-done) | When does a stage count as done? | Response check, or a status below 400 | Step 2 | Proposed |
| [10](#10-one-request-several-flows) | One request matches several flows. Which must allow it? | Every flow that has a run | Step 2 | Proposed |
| [11](#11-flows-that-are-switched-off) | What happens to running requests when a flow is switched off? | Guardian ignores the flow at once | Step 2 | Proposed |
| [12](#12-responses-to-blocked-requests) | What does a blocked client receive? | 409 or 503 with a stable code | Step 3 | Proposed |
| [13](#13-context-in-application-code) | How does application code use the context? | `FlowContext` with `put` and `get` | Step 3 | Proposed |
| [14](#14-requests-at-the-same-time) | Two requests for one run at the same time? | Reject the second one | Step 3 | Proposed |
| [15](#15-failure-after-the-handler-ran) | The handler ran, but Guardian cannot save the run? | Return the response, report an error | Step 3 | Proposed |
| [16](#16-body-size-and-streaming) | How much of a body is kept in memory? | 1 MiB, only when needed | Step 3 | Proposed |
| [17](#17-place-in-the-filter-chain) | Before or after Spring Security? | After | Step 3 | Proposed |
| [18](#18-starting-a-flow-again) | A browser starts the same flow twice? | The new run replaces the old one in the cookie | Step 3 | Proposed |
| [19](#19-lost-responses) | The browser never received the new cookie? | It starts again; use `SERVER` where that hurts | Step 4 | Proposed |
| [20](#20-context-too-large-for-the-cookie) | The context does not fit in the cookie? | Keep it in Redis for that stage | Step 4 | Proposed |
| [21](#21-shared-keys) | Where do the cookie and index keys come from? | Deployment configuration | Step 3 | Proposed |
| [22](#22-types-in-lookups) | Is `12345` the same as `"12345"` in a lookup? | No | Step 5 | Proposed |
| [23](#23-who-a-run-belongs-to) | Is a run tied to a signed-in user? | Optional, off by default | Step 5 | Proposed |
| [24](#24-stage-ttl) | Is the stage TTL required? | Open on the server | Step 2 | Proposed |
| [25](#25-environments-and-audiences) | How are environments and audiences kept apart? | Separate keys and Redis data | Step 3 | Proposed |

**Review these first**, because they shape what users of Guardian experience and are hard to change later: 8, 9, 10, 15 and 18.

## Configuration

### 1. Supported platforms

**Agreed on 24 December 2026:** Java 17 or later, and both Spring Boot 3 and 4, for Servlet applications.

Java 8 was considered for wider adoption and rejected. The SDK's main libraries do run on it, but it would need an older code style, Jackson 2 and a separate starter for Spring Boot 2.

**How, still to be confirmed in step 1:**

- Support Spring Boot 3.5, the last 3.x version, and 4.x. Every build tests the starter with both.
- Aim for one starter. If that needs workarounds that are hard to understand, use one starter for each version instead.

These parts differ between 3.5.16 and 4.2.1:

| Part | Spring Boot 3.5 | Spring Boot 4.2 |
|---|---|---|
| Redis auto-configuration | `RedisAutoConfiguration` | `DataRedisAutoConfiguration`, in another package and module |
| `HealthIndicator` | In `spring-boot-actuator` | In `spring-boot-health`, in another package |
| Jackson | 2 | 3, with 2 still available |
| Spring Framework | 6.2 | 7.1 |

### 2. Libraries in the core

**Recommendation:** `guardian-core` depends only on:

- `dev.cel:cel` in the server's version (0.16.0)
- Jackson 3 for JSON, never visible in the public API
- Nimbus JOSE JWT for the encrypted cookie, instead of our own cryptography
- SLF4J

It uses the JDK for HTTP and HMAC. Redis access is an interface in the core, and the starter implements it with Spring Data Redis.

**Risk:** CEL brings Guava, Protobuf, ANTLR and RE2J, about 8 MB. In a test it failed at startup with Guava 20 on the classpath (`NoSuchMethodError`). Find the oldest Guava that works in step 1, and decide then whether the CEL dependencies need to be relocated into Guardian's own packages.

Jackson 3 can run next to the Jackson 2 of Spring Boot 3, because its packages have other names. Both share `jackson-annotations`, and Jackson 3.1 needs version 2.21 of it. Spring Boot 3.5.16 has that version. Check in step 1 which older 3.5 releases do.

CEL also accepts only `Long` for integers, not `Integer`. JSON has to be read accordingly.

### 3. Startup without a configuration

Without a configuration the SDK does not know which requests are protected.

**Recommendation:** the application does not start when the first load fails, after a limited number of attempts. `guardian.configuration.required=false` turns this off for development: requests then pass unchecked until the first load succeeds, with a clear warning.

**Cost:** while guardian-server is down, applications cannot restart or scale up.

**Alternative:** also keep the last configuration in the shared Redis and start from it. This removes the cost above and can be added later without breaking anything.

### 4. Outdated or broken configuration

**Recommendation:**

- Ask for changes every 30 seconds, with some random delay, using `If-None-Match`.
- When a refresh fails, keep the last valid configuration without a time limit. Report its age in health and metrics.
- Replace the configuration only as a whole. If one flow version cannot be used, for example because its expression does not compile or `contractVersion` is unknown, keep the previous configuration.

### 5. New versions across services

A flow can span services. If service A starts a run on version 2 before service B has loaded version 2, B cannot check that run.

**Recommendation:** when a published version is new to an instance, start new runs on it only after two refresh intervals. Until then, use the previously published version. A version the instance has known for longer, as in a rollback, is used at once. If a run still has an unknown version, answer 503, trigger a refresh in the background, and let the client retry.

**Cost:** publishing takes about a minute to have an effect, and the console does not say so yet.

## Rules of a flow

### 6. Values in expressions

The server fixes the names: `request.method`, `path`, `headers`, `query`, `body`, `route`, and `response.statusCode`, `headers`, `body`. It does not fix what they contain. The console already relies on the rules marked with †.

| Value | Recommendation |
|---|---|
| `method` | Upper case |
| `path` | The path that Spring uses to choose the handler, without the context path and query. If the two could differ, a request such as `/payments/` or `/%70ayments` could reach the handler without being checked. |
| `headers` | Names in lower case †. Values are text †. Repeated headers are joined with `, `. |
| `query` | Text †. Repeated parameters are joined with a comma, as Spring does for a `String` parameter. |
| `body` | JSON objects and form data as a map. Everything else, including no body, is an **empty map**. |
| Numbers | JSON integers become 64-bit integers, others become doubles. An integer beyond 64 bits is an expression error. |
| `route` | Not available in version 1, because the filter runs before Spring selects the handler. |

The empty map matters. Tests with the server's CEL version show that `has(request.body.id)` is `false` for an empty map, but an **error** when the body is missing, null or a list. The forms in the console produce such checks.

**Follow-up on the server:** reject `request.route` in expressions until the SDK supports it. Today the server accepts it.

### 7. Expression errors

CEL reports an error when a request lacks a value that the expression reads.

**Recommendation:** an error never counts as success.

| Expression | On an error |
|---|---|
| `requestMatcher` | `ENFORCE` blocks the request, `MONITOR` reports it, otherwise it is not a match |
| `requestValidator` | A violation |
| `responseValidator` | The stage is not done |
| `lookupParams` | No run found |
| `indexParams` | The run moves on without an index, and the error is reported |

A matcher cannot block unrelated requests as long as it also tests the method or path: CEL evaluates `false && <error>` to `false`, in either order. A matcher that reads only the body can block them.

**Follow-up on the server:** warn about a matcher that tests neither the method nor the path.

### 8. Monitor and context-only modes

The enforcement mode belongs to the environment, and context propagation to the version. They are independent, and the specification leaves open how they combine.

| Mode | Checks | Blocks | Run moves on |
|---|---|---|---|
| `ENFORCE` | Yes | Yes | Only when everything passes |
| `MONITOR` | Yes | No | Always, to the stage that really happened |
| `DISABLED` (context only) | No | No | Always, to the stage that really happened |

**Recommendation:** in `MONITOR`, record on the run that it deviated, and report each violation once. When no run or more than one is found, report it and change nothing.

**Alternative:** never move after a violation. One skipped stage then makes all later stages report violations too, which hides the cause and makes `MONITOR` useless for deciding when to enforce.

A mode can change while runs are in progress, and it applies to them at once. A run that deviated in `MONITOR` can therefore be blocked after a change to `ENFORCE`.

With **context propagation off**, `context` is always empty and `put` has no effect. Lookups cannot work either, because index values come from the context.

**Follow-up on the server:** reject lookups, index parameters and uses of `context` when context propagation is off. Today the server accepts them, although a stage that needs a lookup could then never find its run.

### 9. When a stage counts as done

**Recommendation:**

- With a `responseValidator`, it alone decides.
- Without one, a status below 400 means done.
- An exception from the handler never means done.
- When the stage is not done, the client receives the original response and the run stays where it was, so the client can try again.

A failed response check is therefore not a violation. A declined payment is a normal outcome, and the business logic has already run.

**Alternative:** replace the response with an error. This hides the real result from the client without undoing it.

### 10. One request, several flows

The specification says that a violation in one enforced flow may not be ignored because another flow allows the request. It also calls a request without a run a violation. Together, this makes a shared endpoint unusable: `POST /payments` used by both a booking and a gift card flow would always be blocked by the flow that the user is not in.

**Recommendation:**

- A flow that has a run for the request must allow it. If one of them does not, the request is blocked.
- A flow without a run is skipped when another flow has one.
- When no matching flow has a run, it is a violation.

The handler runs once. Runs are saved one after another and not as one transaction. If one fails, the others stay saved and the failure is reported.

**This changes the specification**, so it needs an explicit decision.

### 11. Flows that are switched off

A flow is switched off for an environment or for some audiences. `flow.enabled` is then `false`. A flow whose setting was removed is no longer delivered at all.

**Recommendation:** in both cases, ignore the flow from the next refresh on, also for runs that are in progress. This makes the switch in the console an emergency stop when a flow blocks real users.

**Alternative:** only prevent new runs. Existing runs stay protected, but a faulty flow keeps blocking until they expire.

## Requests

### 12. Responses to blocked requests

**Recommendation:** `application/problem+json` with a stable `code`, like the server. It names no flow, stage or expression. Applications can replace the response with their own bean.

| Status | Code | Meaning |
|---|---|---|
| 409 | `FLOW_VIOLATION` | Wrong order, timing, repetition or a failed request check |
| 409 | `FLOW_RUN_NOT_FOUND` | No run, an expired run, or more than one possible run |
| 409 | `FLOW_RUN_BUSY` | Another request for this run is being handled |
| 413 | `FLOW_BODY_TOO_LARGE` | See decision 16 |
| 503 | `FLOW_UNAVAILABLE` | Redis is not available, or the version is not loaded yet |

Only `ENFORCE` blocks. In the other modes the request continues, also without Redis, and the context is then empty.

### 13. Context in application code

**Recommendation:** an injectable `FlowContext`.

```java
flowContext.put("bookingId", booking.id());
long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
```

- `put` applies to every run of the current request. The whitelist of the stage then decides what is kept.
- `get` returns a value when all runs of the request agree on it, and fails when they differ. `runs()` gives access to each run.
- Allowed values are text, booleans, numbers, lists and maps with text keys. Anything else fails at `put`. A whitelist entry names a top-level key.
- For a request that no flow covers, `put` has no effect and `get` returns nothing, so the same code works without Guardian.
- It works on the request thread. Other threads do not see it.

### 14. Requests at the same time

**Recommendation:** lock the run in Redis for as long as the handler runs, for 30 seconds at a time with renewal. A second request for that run is rejected at once with `FLOW_RUN_BUSY`. When saving, one Lua script checks the owner of the lock and the revision of the run.

**Alternative:** let the second request wait. After a double click it would be rejected anyway, because the stage is already done.

The lock does not make business logic run exactly once. Applications that call external systems still need their own idempotency keys, and the documentation has to say so.

### 15. Failure after the handler ran

The payment went through, and then Redis fails or the lock is lost before Guardian saves the run.

**Recommendation:** return the original response, leave the run where it was, and report an error. The next stage is then rejected as out of order.

**Alternative:** return an error. A client is likely to retry on an error, which can charge the customer twice. That is worse than a flow that has to be started again.

### 16. Body size and streaming

**Recommendation:**

- Read a request body only when an expression reads `request.body`, and keep up to 1 MiB. In `ENFORCE`, answer 413 for a larger one.
- Hold back the response of a protected request up to 1 MiB, because the cookie has to be sent before the body. For a larger one, decide at that point. If the response check reads `response.body`, the stage is not done.
- Support asynchronous handlers. Do not support server-sent events or other endless responses on a stage.
- Make both limits configurable.

### 17. Place in the filter chain

**Recommendation:** after Spring Security. Requests that are not allowed anyway never reach Guardian, and the signed-in user is known.

## Runs and cookies

### 18. Starting a flow again

A user double-clicks, reloads, or opens a second tab. Every start creates a run, and two runs of one flow in the cookie make the next request ambiguous.

**Recommendation:** the newest run replaces the older run of the same flow in the cookie. The older one stays in Redis until it expires, so a lookup, for example from a payment webhook, still finds it.

**Cost:** with two bookings in two tabs, only the newer one can continue through the cookie.

**Alternative:** keep several runs and choose the one whose `requestValidator` passes. This supports two tabs, but only for flows that compare something like a booking ID. All others would fail after a double click.

### 19. Lost responses

With `CLIENT` storage the context exists only in the cookie. If the response is lost, the browser still has the old cookie, whose revision is no longer valid.

**Recommendation:** reject it with `FLOW_RUN_NOT_FOUND`, and let the user start again. Recommend `SERVER` storage in the documentation for stages where this is not acceptable, such as after a payment.

The same applies when two parallel responses set the cookie: the last one wins. Version 1 does not repair this.

### 20. Context too large for the cookie

**Recommendation:** the limit is about 3,800 encoded bytes. When the context does not fit, keep it in Redis for that stage and report a warning. The run records where its context is, so the next stage finds it. Context is never cut off.

**Alternative:** fail. At that point the business logic has already run, so the user would be stuck.

### 21. Shared keys

One key encrypts the cookie and another one hashes index values. All services of a flow need the same two keys within an environment, and neither may be the HMAC secret of a service.

**Recommendation:** each key has an ID and comes from the deployment configuration, like the master key of the server. New values use the active key. Old keys are still accepted, so keys can be changed without interrupting runs.

**Local development:** the cookie is called `__Host-flow-state` and needs HTTPS. `guardian.cookie.secure=false` allows plain HTTP under the name `flow-state`.

### 22. Types in lookups

**Recommendation:** types are compared strictly. The number `12345` in a JSON body does not match the text `"12345"` from a query parameter. An expression converts explicitly, as in `string(context.bookingId)`. Integers of all Java types are equal, and null, doubles and nested values are not allowed. In CEL, `12345 == "12345"` is also false.

One missing value makes the whole expression an error, also for its other groups. If a value is optional, the expression has to test for it.

### 23. Who a run belongs to

A run ID in an encrypted cookie does not prove who the user is, and an index match is not authentication.

**Recommendation:** applications can provide a `SubjectProvider`. Without one, runs belong to nobody.

- A run takes the first subject it sees, so a user can sign in halfway.
- After that, a request with another subject does not find the run.
- A request without a subject is rejected when it comes with a cookie, and accepted when it comes through a lookup, because webhooks have no user.

### 24. Stage TTL

The server requires a TTL on every stage except the last ones. Making it optional is being discussed on the server: an empty TTL would mean the longest `delayMaxMs` of the next stages.

**Recommendation:** read the TTL in one place in the core, so that this change stays small. Until the server changes, a missing TTL on such a stage makes the configuration invalid.

Independent of that:

- Redis provides the time, so that clocks of different servers do not matter.
- After the last stage, a marker remains for the TTL of the stage before it, so that an old cookie cannot continue the run.
- An expired cookie entry is reported as expired and not as missing, which makes logs easier to read.

### 25. Environments and audiences

A staging cookie must not work in production, and two teams that share a staging environment must not find each other's runs.

**Recommendation:**

- Use different keys in every environment (decision 21), so that a cookie or an index value from another environment is useless.
- Start every Redis key with the environment ID and the audience ID, so that environments and teams can share a Redis. Take the environment ID from the configuration that the server delivers.
- Write both into the run. If they do not match the instance, treat the run as not found.
- Show the environment and the audience in the health information. A misspelled audience ID is not an error: the instance silently uses the setting for the whole environment.

**Consequence:** a run cannot continue on an instance with another audience ID. When a flow spans several services, a team needs its own instance of each.

## Changes needed on the server

None of these block the SDK. They come from the decisions above.

| From | Change |
|---|---|
| 6 | Reject `request.route` until the SDK supports it |
| 7 | Warn about a matcher that tests neither the method nor the path |
| 8 | Reject lookups, index parameters and uses of `context` when context propagation is off |
| 24 | Decide whether the TTL becomes optional |
