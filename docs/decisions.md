# Decisions for the Java SDK

These are the choices that the specification leaves open, and those that the server and the console have changed since. All of them are agreed, and the code follows them. A change to a decision is made here first.

| Status | Meaning |
|---|---|
| Accepted | Agreed as first recommended |
| Changed | Agreed, but differently from the first recommendation, or more precisely |

## Overview

| # | Question | Answer | Needed for | Status |
|---|---|---|---|---|
| [1](#1-supported-platforms) | Which Java and Spring Boot versions? | Java 17, Spring Boot 3 and 4 | Step 1 | Accepted |
| [2](#2-libraries-in-the-core) | Which libraries may the core bring along? | Jackson 2 streaming and SLF4J. CEL is inside the jar, under our own package names | Step 1 | Changed |
| [3](#3-startup-without-a-configuration) | What if no configuration can be loaded at startup? | Start from the last one in Redis, otherwise do not start | Step 1 | Changed |
| [4](#4-outdated-or-broken-configuration) | What if a later refresh fails, or a version is broken? | Keep the last valid one. A broken version affects only its flow | Step 1 | Changed |
| [5](#5-new-versions-across-services) | When may new runs use a newly published version? | 60 seconds after it was published, at the same time in every service | Step 1 | Changed |
| [6](#6-values-in-expressions) | What exactly do expressions see? | What Spring gives to the handler | Step 2 | Changed |
| [7](#7-expression-errors) | What if an expression fails? | Never counts as a match or a pass | Step 2 | Accepted |
| [8](#8-monitor-and-context-only-modes) | How do runs move when nothing is enforced? | They follow what really happened, and nothing is ever blocked | Step 2 | Changed |
| [9](#9-when-a-stage-counts-as-done) | When does a stage count as done? | Response check, or a status below 400 | Step 2 | Accepted |
| [10](#10-one-request-several-flows) | One request matches several flows. Which must allow it? | Every flow that has a run | Step 2 | Changed |
| [11](#11-flows-that-are-switched-off) | What happens to running requests when a flow is switched off? | Guardian ignores the flow at once | Step 2 | Accepted |
| [12](#12-responses-to-blocked-requests) | What does a blocked client receive? | 409 or 503 with a stable code | Step 3 | Accepted |
| [13](#13-context-in-application-code) | How does application code use the context? | `FlowContext` with `put` and `get` | Step 3 | Accepted |
| [14](#14-requests-at-the-same-time) | Two requests for one run at the same time? | Reject the second one | Step 3 | Accepted |
| [15](#15-failure-after-the-handler-ran) | The handler ran, but Guardian cannot save the run? | Return the response, report an error | Step 3 | Accepted |
| [16](#16-body-size-and-streaming) | How much of a body is kept in memory? | 1 MiB, only when needed | Step 3 | Accepted |
| [17](#17-place-in-the-filter-chain) | Before or after Spring Security? | After | Step 3 | Accepted |
| [18](#18-starting-a-flow-again) | A browser starts the same flow twice? | The new run replaces the old one in the cookie | Step 3 | Accepted |
| [19](#19-lost-responses) | The browser never received the new cookie? | It starts again; use `SERVER` where that hurts | Step 4 | Accepted |
| [20](#20-context-too-large-for-the-cookie) | The context does not fit in the cookie? | Keep it in Redis for that stage | Step 4 | Accepted |
| [21](#21-shared-keys) | Where do the cookie and index keys come from? | Deployment configuration | Step 3 | Accepted |
| [22](#22-types-in-lookups) | Is `12345` the same as `"12345"` in a lookup? | No | Step 5 | Accepted |
| [23](#23-who-a-run-belongs-to) | Is a run tied to a signed-in user? | Optional. One property with Spring Security | Step 5 | Changed |
| [24](#24-stage-ttl) | Is the stage TTL required? | Yes, except on the last stages | Step 2 | Accepted |
| [25](#25-environments-and-audiences) | How are environments and audiences kept apart? | Separate keys and Redis data | Step 3 | Accepted |

## Configuration

### 1. Supported platforms

**Agreed:** Java 17 or later, and both Spring Boot 3 and 4, for Servlet applications.

Java 8 was considered for wider adoption and rejected. The SDK's main libraries do run on it, but it would need an older code style, Jackson 2 and a separate starter for Spring Boot 2.

**How:** one starter supports Spring Boot 3.5, the last 3.x version, and 4.x. It is compiled against 3.5, and every build compiles and runs its tests with both.

Spring Boot 3.5 gets no more free updates: 3.5.16 is the last release, and some of its vulnerabilities are only fixed in Spring Boot 4 or with commercial support. The SDK keeps supporting it, because many companies still use it and the starter does not bring it along. We recommend Spring Boot 4.

These parts differ between 3.5.16 and 4.2.1:

| Part | Spring Boot 3.5 | Spring Boot 4.2 |
|---|---|---|
| Redis auto-configuration | `RedisAutoConfiguration` | `DataRedisAutoConfiguration`, in another package and module |
| `HealthIndicator` | In `spring-boot-actuator` | In `spring-boot-health`, in another package |
| Jackson | 2 | 3, with 2 still available |
| Spring Framework | 6.2 | 7.1 |

### 2. Libraries in the core

An SDK shares the classpath of the application. Every library that it brings along can clash with the version that the application needs.

**Agreed:** `guardian-core` depends only on

- `jackson-core` 2, the streaming parser, to read JSON
- SLF4J
- from step 3, Nimbus JOSE JWT for the encrypted cookie, instead of our own cryptography

It uses the JDK for HTTP and HMAC. Redis access is an interface in the core, and the starter implements it with Spring Data Redis.

**CEL is part of the jar, under Guardian's own package names.** The build moves `dev.cel:cel` 0.16.0 and everything it needs to `io.github.prottayray.guardian.core.internal.shaded`. This was tested by running the same expressions with other versions on the classpath:

| Library | CEL 0.16.0 brings | Works from | Fails with |
|---|---|---|---|
| Protobuf | 4.36.2 | 4.36 | 3.19, 3.21, 3.25, 4.28, 4.29, 4.31, 4.33, 4.35 |
| Guava | 33.7.2 | 31.1 | 20, 23, 25.1, 28.2, 30.1.1 |
| ANTLR | 4.13.2 | 4.10 | 4.7.2, 4.9.3 |

Generated Protobuf code does not run on an older library. So CEL would break every application that uses gRPC with any release before 4.36, or force a new version of Protobuf on it.

- **Cost:** the jar has about 8 MB.
- The moved classes are not part of the public API, and a test keeps them out of it.
- `META-INF/THIRD-PARTY-NOTICES.txt` lists the bundled libraries. Scanners that only read package names do not see them, so our own scan covers them through the lock files.

**Why Jackson 2 and only its parser:**

| | Spring Boot 3.5 | Spring Boot 4 |
|---|---|---|
| Jackson 3 | Fails with `NoClassDefFoundError` before 3.5.13, because Jackson 3.1 needs `jackson-annotations` 2.21 and those releases have 2.19 | Already there |
| Jackson 2 with `databind` | Already there | Becomes visible to Spring, which can then choose it for the JSON of the application |
| **Jackson 2, only `jackson-core`** | Already there | No effect. Spring looks for `databind`, and Jackson 3 uses other package names. Boot 4 manages its version too |

The parser needs no other library. It can also reject duplicate names, which [decision 6](#6-values-in-expressions) needs, and it gives CEL the number types that it accepts. The price is that the core maps the configuration by hand, which gives better messages when something is missing.

### 3. Startup without a configuration

Without a configuration the SDK does not know which requests are protected.

**Agreed:** the first configuration is loaded before the application accepts requests.

1. Load it from guardian-server. Problems that can pass, such as a timeout, are tried again until `guardian.configuration.startup-timeout` (30 seconds) is over. A rejected signature is not tried again.
2. If the server cannot be reached, use the last valid configuration from the runtime Redis, and report its age. So applications can restart and scale up while guardian-server is down. **Built in step 3**, when Redis arrives. The copy is protected with the keys of [decision 21](#21-shared-keys), because someone who can write to Redis must not be able to change what is enforced.
3. Otherwise the application does not start, and the message says what to change.

A rejected signature never falls back to Redis: a revoked credential has to have an effect.

`guardian.configuration.required=false` is for development. The application then starts without a configuration, with a warning. Requests pass unchecked until the first load succeeds.

### 4. Outdated or broken configuration

**Agreed:**

- Ask for changes every 30 seconds, minus a random part of up to a fifth, using `If-None-Match`.
- When a refresh fails, keep the last valid configuration without a time limit. Report its age in health and metrics.
- An answer is used as a whole or not at all. An unknown `contractVersion`, a missing field or an unreadable setting rejects all of it, and so does a load that stops halfway.
- **A version that cannot be used affects only its flow.** This is the case when an expression does not compile, or when a stage is incomplete. The settings of all flows still apply, so another flow can be switched off in an emergency.

**What new runs of the affected flow use:** the version before it, as delivered by the server ([decision 5](#5-new-versions-across-services)). If that one is broken too, the version that this instance used last. If there is none, no new runs start, and the flow cannot protect its first request. Every new configuration that contains a broken version is reported with an error in the log that names the flow, the version, the stage and the problem.

A run that already uses the broken version cannot be checked. In `ENFORCE` its requests get 503 `FLOW_UNAVAILABLE`.

### 5. New versions across services

A flow can span services. If service A starts a run on version 2 before service B has loaded version 2, B cannot check that run.

"New to this instance" is not a good rule: an instance that starts just after a publication would use the new version at once, while others do not know it yet.

**Agreed:** the server decides from when a version is used, and delivers this time. All instances then change at the same moment, whenever they started.

| Rule on the server, for each environment and audience | |
|---|---|
| Version was not published there before, or less than 60 seconds ago | New runs use it 60 seconds after its first publication there |
| Version was published there earlier, as in a rollback | New runs use it at once, because every SDK already has it |
| Until then | New runs use the version before it |

- An instance refreshes at least every 30 seconds, so it has two chances to load a version before it is used. `guardian.configuration.refresh-interval` cannot be longer than 30 seconds for that reason.
- The first publication of a flow has no version before it. Until its time comes, the flow is treated as not published, in every service.
- Mode, and on or off, always apply at once.
- If a run still has an unknown version, answer 503 `FLOW_UNAVAILABLE`, refresh in the background, and let the client retry.
- The clocks of the application servers do not matter. The SDK takes the difference between `effectiveAt` and `deliveredAt`, which both come from the server, and measures it from the moment it received the answer.

**Cost:** publishing a new version takes a minute to have an effect. The server knows the time, so the console can show it.

**Needed from the server** (see [the end](#changes-needed-on-the-server)). Until it delivers these fields, a published version is used at once.

## Rules of a flow

### 6. Values in expressions

The server fixes the names: `request.method`, `path`, `headers`, `query`, `body`, and `response.statusCode`, `headers`, `body`. The console already relies on the rules marked with †.

**Principle:** an expression sees what Spring gives to the handler. Every difference between the two is a way around the checks. The cases below were tried with Spring Boot 3.5.16 and 4.2.1.

| Value | Agreed |
|---|---|
| `method` | Upper case. **`HEAD` appears as `GET`**, because Spring serves it with the handler for `GET` |
| `path` | Without the context path and query. Percent-encoding is decoded and path parameters are removed, one segment at a time. A trailing slash is removed. An encoded slash stays `%2F` |
| `headers` | Names in lower case †. Values are text †. Repeated headers are joined with `, ` |
| `query` | Text †. **All parameters that `@RequestParam` reads:** the query string, and the fields of a form or multipart body. Repeated ones are joined with a comma, as Spring does for a `String` |
| `body` | JSON as it is, with objects as maps. A form as a map with the same values as `query`. **No body is an empty map** |
| Numbers | JSON integers become 64-bit integers, others become doubles. An integer beyond 64 bits is an expression error |

**A body that cannot be read is an error, not an empty map,** as soon as an expression reads it. This covers other content types such as multipart, invalid JSON, more than one JSON value, and duplicate names. Otherwise a stage that is matched by its body could be skipped by sending another content type.

The empty map for no body matters too: `has(request.body.id)` is `false` for an empty map, but an error when the body is missing, null or a list. The forms in the console produce such checks.

**What was tried, and what covers it:**

| Request | Spring | Covered by |
|---|---|---|
| `HEAD /payments` | Runs the `GET` handler | `HEAD` appears as `GET` |
| `/%70ayments`, `/payments;a=b` | Runs the handler for `/payments` | Decoded path without parameters |
| `/pay/7;a=b` | The handler receives `7` | The same |
| `/payments/` | 404, unless an application allows it | Trailing slash removed. If there is no handler, nothing happens |
| `//payments`, `/x/../payments`, `/PAYMENTS` | 404 | Nothing needed |
| `/pay/a%2Fb` | 400 from Tomcat, but it can be allowed | `%2F` stays visible |
| `?x=1` with `x=2` in a form | The handler receives `1,2` | `query` holds the same parameters |
| `?x=1` with `x=3` in a multipart body | The handler receives `3,1` | The same |
| `{"id":1,"id":2}` | The handler receives `2` | An error |
| `{"id":1}{"id":2}` | Boot 3.5 reads the first, Boot 4 answers 400 | An error |
| JSON in UTF-16 | Read normally | Read normally |
| `_method` and `X-HTTP-Method-Override` | Ignored, unless an application adds a filter | Guardian runs after such filters and sees the changed method |

**What stays with the application,** and has to be in the documentation: `"5"` and `5.7` are accepted by Spring for a `Long`, but an expression sees text and a double. This rejects too much and never too little. Applications that make paths or JSON names case-insensitive, or that give a field several JSON names, have to consider this in their expressions.

`request.route` does not exist, because the filter runs before Spring selects the handler. The server rejects it. A matcher that compares the path with a text that ends in `/`, or the method with `HEAD`, can never match, so the server rejects this too.

### 7. Expression errors

CEL reports an error when a request lacks a value that the expression reads.

**Agreed:** an error never counts as success.

| Expression | On an error |
|---|---|
| `requestMatcher` | `ENFORCE` blocks the request, `MONITOR` reports it, otherwise it is not a match |
| `requestValidator` | A violation |
| `responseValidator` | The stage is not done |
| `lookupParams` | No run found |
| `indexParams` | The run moves on without an index, and the error is reported |

A matcher cannot block unrelated requests as long as it also tests the method or path: CEL evaluates `false && <error>` to `false`, in either order. A matcher that reads only the body can block them.

The server warns about such a matcher.

### 8. Monitor and context-only modes

The enforcement mode belongs to the environment, and context propagation to the version. They are independent, and the specification leaves open how they combine.

| Mode | Checks | Blocks | Run moves on |
|---|---|---|---|
| `ENFORCE` | Yes | Yes | Only when everything passes |
| `MONITOR` | Yes | No | Always, to the stage that really happened |
| `DISABLED` (context only) | No | No | Always, to the stage that really happened |

**In `MONITOR` and `DISABLED`, Guardian never changes the response, also not when Guardian itself fails.** No request is blocked, delayed by a retry or answered with an error because of a missing Redis, a broken version or an unreadable cookie.

**Agreed:** in `MONITOR`, record on the run that it deviated, and report each violation once. When no run or more than one is found, report it and change nothing.

**Rejected:** never move after a violation. One skipped stage then makes all later stages report violations too, which hides the cause and makes `MONITOR` useless for deciding when to enforce.

A mode can change while runs are in progress, and it applies to them at once. A run that deviated in `MONITOR` can therefore be blocked after a change to `ENFORCE`.

With **context propagation off**, `context` is always empty and `put` has no effect. Lookups cannot work either, because index values come from the context.

The server rejects lookups, index parameters and uses of `context` when context propagation is off.

### 9. When a stage counts as done

**Agreed:**

- With a `responseValidator`, it alone decides.
- Without one, a status below 400 means done.
- An exception from the handler never means done.
- When the stage is not done, the client receives the original response and the run stays where it was, so the client can try again.

A failed response check is therefore not a violation. A declined payment is a normal outcome, and the business logic has already run.

**Rejected:** replace the response with an error. This hides the real result from the client without undoing it.

### 10. One request, several flows

The specification said that a violation in one enforced flow may not be ignored because another flow allows the request. It also called a request without a run a violation. Together, this makes a shared endpoint unusable: `POST /payments` used by both a booking and a gift card flow would always be blocked by the flow that the user is not in.

**Agreed:**

- A flow that has a run for the request must allow it. If an enforced one does not, the request is blocked.
- An enforced flow without a run is skipped only when another **enforced** flow has one.
- When no enforced flow has a run, it is a violation.

**Publishing a flow in `MONITOR` or `DISABLED` never changes whether a request is blocked.** That is why only a run of an enforced flow can let a request pass. Otherwise anyone could start a run of an unenforced flow to get past an enforced one.

A finished or expired run counts as no run.

The handler runs once. Runs are saved one after another and not as one transaction. If one fails, the others stay saved and the failure is reported.

### 11. Flows that are switched off

A flow is switched off for an environment or for some audiences. `flow.enabled` is then `false`. A flow whose setting was removed is no longer delivered at all.

**Agreed:** in both cases, ignore the flow from the next refresh on, also for runs that are in progress. This makes the switch in the console an emergency stop when a flow blocks real users.

**Rejected:** only prevent new runs. Existing runs stay protected, but a faulty flow keeps blocking until they expire.

## Requests

### 12. Responses to blocked requests

**Agreed:** `application/problem+json` with a stable `code`, like the server. It names no flow, stage or expression. Applications can replace the response with their own bean.

| Status | Code | Meaning |
|---|---|---|
| 409 | `FLOW_VIOLATION` | Wrong order, timing, repetition or a failed request check |
| 409 | `FLOW_RUN_NOT_FOUND` | No run, an expired run, or more than one possible run |
| 409 | `FLOW_RUN_BUSY` | Another request for this run is being handled |
| 413 | `FLOW_BODY_TOO_LARGE` | See decision 16 |
| 503 | `FLOW_UNAVAILABLE` | Redis is not available, or the version is not loaded yet |

Only `ENFORCE` blocks. In the other modes the request continues, also without Redis, and the context is then empty.

### 13. Context in application code

**Agreed:** an injectable `FlowContext`.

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

**Agreed:** lock the run in Redis for as long as the handler runs, for 30 seconds at a time with renewal. A second request for that run is rejected at once with `FLOW_RUN_BUSY`. When saving, one Lua script checks the owner of the lock and the revision of the run.

**Rejected:** let the second request wait. After a double click it would be rejected anyway, because the stage is already done.

The lock does not make business logic run exactly once. Applications that call external systems still need their own idempotency keys, and the documentation has to say so.

### 15. Failure after the handler ran

The payment went through, and then Redis fails or the lock is lost before Guardian saves the run.

**Agreed:** return the original response, leave the run where it was, and report an error. The next stage is then rejected as out of order.

**Rejected:** return an error. A client is likely to retry on an error, which can charge the customer twice. That is worse than a flow that has to be started again.

### 16. Body size and streaming

**Agreed:**

- Read a request body only when an expression reads `request.body`, and keep up to 1 MiB. In `ENFORCE`, answer 413 for a larger one.
- Hold back the response of a protected request up to 1 MiB, because the cookie has to be sent before the body. For a larger one, decide at that point. If the response check reads `response.body`, the stage is not done.
- Support asynchronous handlers. Do not support server-sent events or other endless responses on a stage.
- Make both limits configurable.

### 17. Place in the filter chain

**Agreed:** after Spring Security. Requests that are not allowed anyway never reach Guardian, and the signed-in user is known.

## Runs and cookies

### 18. Starting a flow again

A user double-clicks, reloads, or opens a second tab. Every start creates a run, and two runs of one flow in the cookie make the next request ambiguous.

**Agreed:** the newest run replaces the older run of the same flow in the cookie. The older one stays in Redis until it expires, so a lookup, for example from a payment webhook, still finds it.

**Cost:** with two bookings in two tabs, only the newer one can continue through the cookie.

**Rejected:** keep several runs and choose the one whose `requestValidator` passes. This supports two tabs, but only for flows that compare something like a booking ID. All others would fail after a double click.

### 19. Lost responses

With `CLIENT` storage the context exists only in the cookie. If the response is lost, the browser still has the old cookie, whose revision is no longer valid.

**Agreed:** reject it with `FLOW_RUN_NOT_FOUND`, and let the user start again. Recommend `SERVER` storage in the documentation for stages where this is not acceptable, such as after a payment.

The same applies when two parallel responses set the cookie: the last one wins. Version 1 does not repair this.

### 20. Context too large for the cookie

**Agreed:** the limit is about 3,800 encoded bytes. When the context does not fit, keep it in Redis for that stage and report a warning. The run records where its context is, so the next stage finds it. Context is never cut off.

**Rejected:** fail. At that point the business logic has already run, so the user would be stuck.

### 21. Shared keys

One key encrypts the cookie and another one hashes index values. All services of a flow need the same two keys within an environment, and neither may be the HMAC secret of a service.

**Agreed:** each key has an ID and comes from the deployment configuration, like the master key of the server. New values use the active key. Old keys are still accepted, so keys can be changed without interrupting runs.

**Local development:** the cookie is called `__Host-flow-state` and needs HTTPS. `guardian.cookie.secure=false` allows plain HTTP under the name `flow-state`.

### 22. Types in lookups

**Agreed:** types are compared strictly. The number `12345` in a JSON body does not match the text `"12345"` from a query parameter. An expression converts explicitly, as in `string(context.bookingId)`. Integers of all Java types are equal, and null, doubles and nested values are not allowed. In CEL, `12345 == "12345"` is also false.

One missing value makes the whole expression an error, also for its other groups. If a value is optional, the expression has to test for it.

### 23. Who a run belongs to

A run ID in an encrypted cookie does not prove who the user is, and an index match is not authentication.

**Agreed:** this is optional. Without it, runs belong to nobody.

- With Spring Security, `guardian.run.owner=authenticated-user` uses the name of the signed-in user. No code is needed.
- For everything else, an application provides a `SubjectProvider` bean.

The rules are the same for both:

- A run takes the first subject it sees, so a user can sign in halfway.
- After that, a request with another subject does not find the run.
- A request without a subject is rejected when it comes with a cookie, and accepted when it comes through a lookup, because webhooks have no user.

### 24. Stage TTL

**Agreed:** the TTL stays required on every stage except the last ones. This makes it certain that every run expires. A version without it cannot be used ([decision 4](#4-outdated-or-broken-configuration)).

- Redis provides the time, so that clocks of different servers do not matter.
- After the last stage, a marker remains for the TTL of the stage before it, so that an old cookie cannot continue the run.
- An expired cookie entry is reported as expired and not as missing, which makes logs easier to read.

### 25. Environments and audiences

A staging cookie must not work in production, and two teams that share a staging environment must not find each other's runs.

**Agreed:**

- Use different keys in every environment (decision 21), so that a cookie or an index value from another environment is useless.
- Start every Redis key with the environment ID and the audience ID, so that environments and teams can share a Redis. Take the environment ID from the configuration that the server delivers.
- Write both into the run. If they do not match the instance, treat the run as not found.
- Show the environment and the audience in the health information. A misspelled audience ID is not an error: the instance silently uses the setting for the whole environment.

**Consequence:** a run cannot continue on an instance with another audience ID. When a flow spans several services, a team needs its own instance of each.

## Changes needed on the server

| From | Change | State |
|---|---|---|
| 5 | Deliver when a published version takes effect, see below | Requested |
| 6 | Reject `request.route`. Reject a path that is compared with a text ending in `/`, and a method compared with `HEAD` | Done |
| 7 | Warn about a matcher that tests neither the method nor the path | Done |
| 8 | Reject lookups, index parameters and uses of `context` when context propagation is off | Done |

### Publication times

Three new fields in the answer of `GET /sdk/v1/flow-versions`. All times are from the clock of the server, as ISO 8601 text in UTC.

| Field | Type | Meaning |
|---|---|---|
| `deliveredAt` | Time | When the server created this page. **Not part of `snapshotId`**, because it changes with every answer |
| `items[].flow.effectiveAt` | Time | From when new runs use `publishedVersionId` |
| `items[].flow.previousVersionId` | Number or null | What new runs use until `effectiveAt`, and afterwards if the published version cannot be used. Null when there was none |

`effectiveAt` and `previousVersionId` belong to the setting of the caller. They are part of `snapshotId`, and they are fixed when the setting changes, so that time passing never changes the ETag.

When a setting gets version *V* at time *now*, for its environment and audiences:

```text
first             = when V was first published to all of these callers, now if never
effectiveAt       = max(now, first + 60 seconds)
previousVersionId = the version that new runs of these callers used just before now:
                    the old version if its effectiveAt has passed, otherwise its previousVersionId.
                    For a new setting for audiences, the same of the setting for the whole environment.
                    Null when there was none, or when the flow was switched off
```

A change of only the mode keeps both fields. The 60 seconds are twice the longest refresh interval of an SDK, and must not be configured lower.
