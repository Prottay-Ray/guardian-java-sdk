# guardian-java-sdk

The Java SDK for Guardian. It runs inside your backend services and makes sure that requests follow the flows you defined, such as *create booking → pay → confirm*. It also carries values, such as a booking ID, from one request to the next.

> **Status, 24 December 2026:** nothing is built yet. This page describes what the SDK has to do and what it can rely on. [docs/decisions.md](docs/decisions.md) explains the choices behind it.

## How Guardian fits together

| Part | Job | State |
|---|---|---|
| [guardian-server](https://github.com/Prottay-Ray/guardian-server) | Stores flows, versions, services and credentials, and delivers the configuration to SDKs | Built |
| [guardian-console](https://github.com/Prottay-Ray/guardian-console) | Where people build and publish flows | Built |
| **guardian-java-sdk** | Checks real requests against the published flows | Next |

The SDK loads its configuration in the background. It never calls guardian-server while it handles a request. The state of each run is in a Redis that all protected services share. It should be separate from the Redis of guardian-server.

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

## What happens to a request

1. Find the stages of this service whose `requestMatcher` matches. Without a match, the request continues untouched and without Redis.
2. Find the run: start a new one, read it from the cookie, or look it up in Redis by values in the request.
3. Lock the run and check the order, timing, repetition and `requestValidator`.
4. Run the application code once. It can read and write the context.
5. Check the response, store the new state, and send the response with the updated cookie.

## What the SDK can rely on

guardian-server is the reference for this contract. Its README describes the signature, and `src/test/resources/hmac-vectors.json` in its repository has test vectors.

### Loading the configuration

`GET /sdk/v1/flow-versions` returns every version that was **ever published for the caller** and has a stage in the calling service, oldest first. "For the caller" means to its whole environment or to its audience.

An application sets its audience with `guardian.audience-id`. It is optional, and Production ignores it. A flow that spans several services needs an instance of each with the same audience.

```text
contractVersion   "1"
snapshotId        also the ETag
environment       id, name, type DEVELOPMENT | STAGING | PRODUCTION
audienceId        null when the request had none
nextCursor        null on the last page
items[]
  flowVersionId, version
  flow            id, name, enabled, enforcementMode, publishedVersionId
                  enforcementMode is DISABLED | MONITOR | ENFORCE
  contextPropagationEnabled
  stages[]        all stages, also those of other services
    id, stageKey, serviceId, serviceName, name, type
    contextStoragePolicy CLIENT | SERVER, null on the last stages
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
- `flow.publishedVersionId` can name a version that is not in the list, when the newest version no longer uses this service.
- `flow` is the current setting for the caller, so it is the same in every version of a flow. A new mode applies at once, also to runs in progress.
- A flow that is switched off is still delivered, with `flow.enabled` set to `false`. A flow without a setting for the caller is not delivered.
- `delayMaxMs` and `repeatMax` are null when there is no maximum.
- Rejected requests are answered with `application/problem+json` and a stable `code`.

### Signing in

An administrator creates a credential for a service and an environment in the console, and receives a credential ID and a secret. The secret is shown once. It is Base64URL without padding, and 32 bytes long after decoding.

- 401 `SDK_AUTHENTICATION_FAILED` covers every reason, from a wrong signature to an inactive service or environment. The reason is only in the server's log.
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

The server only *warns* about two stages with the same matcher and about groups it cannot compare. The SDK must handle both.

## Where the server differs from the specification

The specification was written before the code. Where they disagree, the server is right.

| Topic | Server |
|---|---|
| Delivered versions | Those that were published at least once, not every finalized one |
| Secrets | Encrypted in PostgreSQL, without an external secret manager |
| Signature | Fixed, with test vectors |
| Enforcement mode | Belongs to the setting of an environment, not to the version |
| Environments and audiences | Not in the specification |
| Inactive service | Its SDK cannot sign in any more, so it no longer receives changes |

## Planned modules

| Module | Contains |
|---|---|
| `guardian-core` | Configuration, expressions, flow rules, cookie and storage contracts. No Spring and no Servlet API. |
| `guardian-spring-boot-starter` | The request filter, Redis storage, auto-configuration and `FlowContext`. The only dependency an application adds. |

The SDK needs Java 17 or later, and Spring Boot 3.5 or 4.

## Order of work

Each step ends in something that works and is tested. [docs/decisions.md](docs/decisions.md) says which decisions each step needs.

1. **Configuration:** Gradle modules and checks, signed loading, refresh, compiled expressions.
2. **Flow rules:** stages, order, timing, repetition and modes, in memory and without Spring.
3. **Requests with Redis:** the filter, `SERVER` storage, the encrypted cookie that refers to a run, locks and `FlowContext`.
4. **Context in the cookie:** `CLIENT` storage, and changing between both storages.
5. **Lookups:** indexes in Redis, and the optional owner of a run.
6. **Operation:** metrics, health, failure tests and user documentation.
7. **Proof:** two sample services that share one flow, against a real guardian-server.

## Not in version 1

WebFlux, stages that are not HTTP requests, parallel branches that wait for each other, Redis Cluster, several cookies, API keys, and a guarantee that business logic runs exactly once.

## License

[Apache License 2.0](LICENSE)
