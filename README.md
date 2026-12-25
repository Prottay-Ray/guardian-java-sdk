# guardian-java-sdk

The Java SDK for Guardian. It runs inside your backend services and makes sure that requests follow the flows you defined, such as *create booking → pay → confirm*. It also carries values, such as a booking ID, from one request to the next.

> **Status, 25 December 2026: the SDK does not check requests yet.** Step 1 of the [order of work](#order-of-work) is built: an application loads its flows, checks them and keeps them up to date. [docs/decisions.md](docs/decisions.md) explains the choices behind the SDK.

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
guardian.credential-secret=${GUARDIAN_CREDENTIAL_SECRET}
```

The application starts when it has loaded its flows. If something is missing or wrong, it does not start, and the message says what to change.

### Properties

| Property | Default | Purpose |
|---|---|---|
| `guardian.server-url` | required | Base URL of guardian-server |
| `guardian.credential-id` | required | ID of the credential for this service and environment |
| `guardian.credential-secret` | required | Its secret. Keep it out of files in version control |
| `guardian.service-name` | `spring.application.name` | Name of this service in the console |
| `guardian.audience-id` | none | Separates teams that share an environment. Production ignores it |
| `guardian.instance-id` | host name and a random suffix | Name of this instance in the logs of guardian-server |
| `guardian.enabled` | `true` | `false` switches Guardian off. The other properties are then not needed |
| `guardian.configuration.required` | `true` | `false` lets the application start without flows. Its requests are **not checked** until they can be loaded, so use it only for development |
| `guardian.configuration.refresh-interval` | `30s` | How often to ask for changes, from `1s` to `30s` |
| `guardian.configuration.request-timeout` | `5s` | How long to wait for a complete answer |
| `guardian.configuration.startup-timeout` | `30s` | How long to try again at startup when guardian-server cannot be reached |

### When something goes wrong

| Situation | What happens |
|---|---|
| guardian-server cannot be reached at startup | The application tries again until `startup-timeout`, and then does not start |
| guardian-server rejects the credential at startup | The application does not start |
| A later refresh fails, for any reason | The last flows stay in use without a time limit. The log has one warning, and a message when it works again |
| One version of a flow cannot be used | Only this flow is affected. New runs use the version before it, and the log has an error with the reason |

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
| `guardian-core` | Configuration and expressions. No Spring and no Servlet API | Flow rules, the encrypted cookie and storage contracts |
| `guardian-spring-boot-starter` | Properties and auto-configuration. The only dependency an application adds | The request filter, `FlowContext` and the optional Redis storage |

## Order of work

Each step ends in something that works and is tested. [docs/decisions.md](docs/decisions.md) says which decisions each step needs.

1. **Configuration (built):** Gradle modules and checks, signed loading, refresh, compiled expressions.
2. **Flow rules:** stages, order, timing, repetition and modes, in memory and without Spring.
3. **Requests with the cookie:** the filter, `CLIENT` storage in the encrypted cookie, keys, `FlowContext`, and a saved configuration in a file. All of it without Redis.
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
