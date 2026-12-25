# guardian-java-sdk

The Java SDK for Guardian. It runs inside your backend services and makes sure that requests follow the flows you defined, such as *create booking → pay → confirm*. It also carries values, such as a booking ID, from one request to the next.

> **Status, 25 December 2026: flows whose stages use `CLIENT` storage work.** Steps 1 to 3 of the [order of work](#order-of-work) are built. A version with a `SERVER` stage or a lookup cannot be used yet, and the log says so. The SDK is not released. [docs/decisions.md](docs/decisions.md) explains the choices behind the SDK.

## Use it

The SDK needs Java 17 or later, and a Servlet application with Spring Boot 3.5 or 4. We recommend Spring Boot 4, because 3.5 [no longer gets free security updates](SECURITY.md).

It is not published yet, so install it into your local Maven repository first:

```bash
./gradlew publishToMavenLocal
```

Add the starter. It is the only dependency you need.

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
- All values together have about 2,500 bytes of room in the cookie. `put` throws an exception when a value does not fit, so call it **before** a step that cannot be undone.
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
| `FLOW_RUN_NOT_FOUND` | 409 | The user has not started the flow, or it has expired |
| `FLOW_RUN_BUSY` | 409 | Another request of the same run is being handled. Not used yet |
| `FLOW_BODY_TOO_LARGE` | 413 | The body is larger than `guardian.body.max-request-size`, and a check needs it |
| `FLOW_UNAVAILABLE` | 503 | Guardian cannot check the request at the moment |

Declare a bean to answer in another way. The status is already set:

```java
@Bean
BlockedRequestHandler blockedRequestHandler() {
    return (request, response, reason) -> response.sendRedirect("/start-again?reason=" + reason);
}
```

The reason in detail is only in the log. The log names flows and stages, and never contains values of a request.

### Several services in one flow

A cookie belongs to one host name. So the browser must reach **all services of a flow under the same host name**, for example `www.example.com/bookings` and `www.example.com/payments` behind one gateway. Different ports of a host count as the same.

If your services have names such as `bookings.example.com` and `payments.example.com`, set this in all of them:

```properties
guardian.cookie.domain=example.com
```

The cookies then go to every host below `example.com`. **This has a cost:** each of these hosts can also set such a cookie. If somebody controls one of them, they can give a user a run of their own, although they cannot read or change one. So use it only when you trust all hosts of the domain, and prefer one host name.

**Other clients,** such as mobile apps and scripts, have to keep the cookies and send them back, as a browser does.

**On your own computer,** Chrome and Firefox accept the cookies on `http://localhost`. Safari does not. Set `guardian.cookie.secure=false` there, only for development and in all services of the flow.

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
| `guardian.cookie.domain` | none | Shares the cookies between the hosts of a domain, see [above](#several-services-in-one-flow) |
| `guardian.cookie.secure` | `true` | `false` allows cookies over plain HTTP. Use it only for development |
| `guardian.cookie.max-total-size` | `4KB` | How large all cookies of Guardian can be together |
| `guardian.cookie.max-request-headers-size` | `7KB` | How large the headers of a request can get through a cookie of Guardian. Keep it below the limit of the web server |
| `guardian.body.max-request-size` | `256KB` | The largest request body that an expression can read |
| `guardian.body.max-response-size` | `256KB` | How much of a response is held back until it is clear whether the stage is done |
| `guardian.configuration.file` | none | Where to save the last flows, so that the application can start while guardian-server is down |
| `guardian.configuration.required` | `true` | `false` lets the application start without flows. Its requests are **not checked** until they can be loaded, so use it only for development |
| `guardian.configuration.refresh-interval` | `30s` | How often to ask for changes, from `1s` to `30s` |
| `guardian.configuration.request-timeout` | `5s` | How long to wait for a complete answer |
| `guardian.configuration.startup-timeout` | `30s` | How long to try again at startup when guardian-server cannot be reached |

### When something goes wrong

| Situation | What happens |
|---|---|
| guardian-server cannot be reached at startup | The application tries again until `startup-timeout`. Then it uses the flows in `guardian.configuration.file`, with a warning that says how old they are. Without this file it does not start |
| A new version adds a stage while users are in the middle of the flow | Their runs keep the old version, and its stages still work. The new stage is blocked for them with `FLOW_RUN_NOT_FOUND`, because their run cannot contain it |
| guardian-server rejects the credential at startup | The application does not start, also when there is a saved file |
| A later refresh fails, for any reason | The last flows stay in use without a time limit. The log has one warning, and a message when it works again |
| One version of a flow cannot be used | Only this flow is affected. New runs use the version before it, and the log has an error with the reason |
| The cookies of a user would get so large that the web server refuses the next request | Guardian removes the cookies of other flows, or does not set the new one. The user has to start these flows again, and the log says why |
| Guardian itself has a defect | An enforced flow answers 503. All others let the request pass. The log has an error |

### What to know about your application

- **A run ends at the latest 30 days after it started,** whatever its stages say. The same is true for the values in its context. What you need for longer belongs in the database of your application.
- **Endless responses.** Guardian holds a response back until it is complete or larger than the limit, because cookies come before the body. Server-sent events are sent at once, and the stage then counts as done when they begin.
- **What expressions see** is what Spring gives to your handler. If your application reads paths or JSON names without regard to case, or accepts several names for one field, the expressions have to consider this too.
- **Order of filters.** Guardian runs after Spring Security, at the order -50.
- **Repeated requests.** With `CLIENT` storage, a browser can send an old cookie again and so repeat a stage. It cannot skip one.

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

`GET /sdk/v1/flow-versions` returns every version that was **ever published for the caller** and has a stage in the calling service, oldest first. "For the caller" means to its whole environment or to its audience.

An application sets its audience with `guardian.audience-id`. It is optional, and Production ignores it. A flow that spans several services needs an instance of each with the same audience.

```text
contractVersion   "1"
snapshotId        also the ETag
deliveredAt       time of the server. Not part of the snapshotId
environment       id, name, type DEVELOPMENT | STAGING | PRODUCTION
audienceId        null when the request had none
nextCursor        null on the last page
items[]
  flowVersionId, version
  flow            id, name, enabled, enforcementMode, publishedVersionId,
                  effectiveAt, previousVersionId
                  enforcementMode is DISABLED | MONITOR | ENFORCE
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

- `limit` is 20 by default and 100 at most.
- Send the ETag as `If-None-Match` on the first page. 304 means that nothing changed.
- 409 `SNAPSHOT_CHANGED` means that something was published during the load. Start again without a cursor.
- New runs use `flow.publishedVersionId` from `flow.effectiveAt` on, and `flow.previousVersionId` until then. The latter is null when there was none, and can name a version that is not in the list.
- `flow.publishedVersionId` can name a version that is not in the list, when the newest version no longer uses this service.
- `flow` is the current setting for the caller, so it is the same in every version of a flow. A new mode applies at once, also to runs in progress.
- A flow that is switched off is still delivered, with `flow.enabled` set to `false`. A flow without a setting for the caller is not delivered.
- `delayMaxMs` and `repeatMax` are null when there is no maximum.
- Rejected requests are answered with `application/problem+json` and a stable `code`.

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
| `guardian-core` | Configuration, expressions, flow rules and the encrypted cookie. No Spring and no Servlet API | Runs in Redis |
| `guardian-spring-boot-starter` | Properties, auto-configuration, the request filter and `FlowContext`. The only dependency an application adds | The connection to Redis |

## Order of work

Each step ends in something that works and is tested. [docs/decisions.md](docs/decisions.md) says which decisions each step needs.

1. **Configuration (built):** Gradle modules and checks, signed loading, refresh, compiled expressions.
2. **Flow rules (built):** stages, order, timing, repetition and modes, in memory and without Spring.
3. **Requests with the cookie (built):** the filter, `CLIENT` storage in the encrypted cookie, keys, `FlowContext`, and a saved configuration in a file. All of it without Redis.
4. **Requests with Redis:** `SERVER` storage, locks, changing between both storages, protection against old cookies, and behaviour when Redis is slow or down.
5. **Lookups:** indexes in Redis, and the optional owner of a run.
6. **Operation:** metrics, health, failure tests and user documentation.
7. **Proof:** two sample services that share one flow, against a real guardian-server.

## Not in version 1

WebFlux, stages that are not HTTP requests, parallel branches that wait for each other, Redis Cluster, several cookies, API keys, and a guarantee that business logic runs exactly once.

## Contributing and security

[CONTRIBUTING.md](CONTRIBUTING.md) explains the structure, the checks and the conventions. [SECURITY.md](SECURITY.md) says how to report a vulnerability, and [CHANGELOG.md](CHANGELOG.md) lists what changed.

## License

[Apache License 2.0](LICENSE)
