# How Guardian works

This is for people who want to know what happens inside. To use the SDK, the [README](../README.md) and the documents that it lists are enough. [decisions.md](decisions.md) explains why it works this way.

## The parts

| Part | Job |
|---|---|
| [guardian-server](https://github.com/Prottay-Ray/guardian-server) | Stores flows, versions, services and credentials, and delivers the configuration to SDKs |
| [guardian-console](https://github.com/Prottay-Ray/guardian-console) | Where people build and publish flows |
| **guardian-java-sdk** | Checks real requests against the published flows |

The SDK loads its configuration in the background. It never calls guardian-server while it handles a request.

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
| Storage policy | Says who keeps the run after a stage. **Client-side** (`CLIENT`): the client of the user, encrypted. **Server-side** (`SERVER`): a store of your services, which is Redis |

## What happens to a request

1. Find the stages of this service whose `requestMatcher` matches. Without a match, the request continues untouched, and the store is not asked.
2. Find the run: start a new one, read the one that the client sent, or look it up in the store by values in the request.
3. Check the order, timing, repetition and `requestValidator`. When the run is in the store before or after this stage, lock it first.
4. Run the application code once. It can read and write the context.
5. Check the response, save the new state in the store or give it to the client, and send the response.

## What holds against an attacker

For everybody who has to decide whether Guardian is safe enough. Tests send all of these requests to a real server, with Spring Boot 3.5 and 4: `PathAttackTest`, `PathVariableAttackTest`, `BodyAttackTest`, `LoadAttackTest`, `RunCookiesTest` and `OldCookieSearchTest`.

### Getting around a flow

| Attempt | What happens |
|---|---|
| Write the path in another way: `/%70ay`, `/pay;a=b`, `//pay`, `/x/../pay` | It is the same stage, or the request is blocked |
| `HEAD` instead of `GET`, or `_method` in a form | Guardian sees the method that the handler sees |
| `OPTIONS`, or a method that nobody knows | A stage whose matcher names a method does not match. This is safe when the handler names the same method |
| JSON with duplicate names, two values, comments, another charset or another content type | An expression that needs the body fails, and the request is blocked |
| The same field in the address and in a form | Expressions see both values, joined with a comma |
| Change a cookie, or use one of another flow, environment or audience | It counts as no cookie |
| Send several cookies with the same name | The first one counts |
| Send an old cookie again | With client-side storage, a stage can be repeated until the run expires, but never skipped. With server-side storage, it counts once ([decision 27](decisions.md#27-old-cookies)) |
| Break a rule while the flow is in `MONITOR` or `CONTEXT_ONLY`, and go on in `ENFORCE` | The run is blocked, and has to start again ([decision 8](decisions.md#8-monitor-and-context-only-modes)) |
| Start another flow that has the same request | The first flow still blocks it. Only a flow that somebody has set to share its requests gives way, and only to a run from before, of an enforced flow of the same project ([decision 10](decisions.md#10-one-request-several-flows)) |
| Use the cookie of somebody else | Works, unless [runs belong to their users](users.md) |
| Send many requests at the same time | With server-side storage, one of them gets the run. With client-side storage, all of them can pass |

**What Guardian cannot see.** These ways stay open, and the application has to close them:

- **A second way to the same handler.** Guardian checks requests of clients, not forwards inside the application. Do not forward to a path that the client chooses. A handler that accepts every method, or paths in capital letters, needs a matcher that does the same.
- **A handler that reads values differently.** `request.getParameter("action")` returns the first of several values, and `request.query.action` has all of them. A matcher with `request.query.action == 'pay'` misses `action=pay&action=x`. Tell stages apart by the path, and check fields in the `requestValidator`, where a mismatch blocks the request.
- **A matcher that is narrower than its handler.** Spring reads `+7` and `0x7` as numbers too, so a request with them passes a matcher with `[0-9]+` unchecked. [Write `[^/]+` for a part that changes](applications.md#a-part-of-a-path-that-changes).
- **Requests that are answered before Guardian,** by a filter with an order below -50.

### Bringing the application down

| Attempt | What happens |
|---|---|
| A huge body | Guardian keeps at most 256 KiB, and only when an expression needs it |
| JSON that is nested thousands of times, or has huge numbers | It counts as unreadable |
| An expensive expression or regular expression | Its work is limited ([decision 28](decisions.md#28-failures-and-load)) |
| A body that arrives slowly | It keeps one thread of the server, as it does without Guardian. The timeouts of the server apply |
| Many cookies, or cookies that fill the headers | Guardian removes its own rather than let the server refuse the next request |
| Many bad requests | The log has the first ones and then their number |
| A response that never ends | `text/event-stream` and `application/x-ndjson` are sent at once. **All others are held back until 256 KiB,** so do not make them a stage |
| Redis or guardian-server is down | What happens [depends on the mode of the flow](decisions.md#28-failures-and-load), and other requests go on |

**What to plan for:**

- **Memory:** in the worst case, each request to a stage needs 256 KiB for its body and 256 KiB for its response. With 200 threads that is 100 MiB. `guardian.body.max-request-size` and `guardian.body.max-response-size` lower it.
- **Many runs:** everybody who can call the first stage can start runs. With server-side storage, each one needs room in Redis until it expires. Limit how often a client may call it, as for every other request that stores something.
- **A lookup locks the run that it finds** until its handler is done. Whoever knows the value can keep the user waiting. This is one more reason to [check the caller first](redis.md#let-a-webhook-find-its-run) and to use values that nobody can guess.

## What the SDK relies on

guardian-server is the reference for this contract. [Its document about the API](https://github.com/Prottay-Ray/guardian-server/blob/main/docs/api.md#sdk) describes the signature, and `src/test/resources/hmac-vectors.json` in its repository has test vectors.

### Loading the configuration

Settings and versions are separate, because a version never changes. [Decision 4](decisions.md#4-outdated-or-broken-configuration) says when the SDK loads what.

An application sets its audience with `guardian.audience-id`. It is optional, and Production ignores it. A flow that spans several services needs an instance of each with the same audience.

**`GET /sdk/v1/flows`** returns what every flow does for the caller now, which is its whole environment or its audience.

```text
contractVersion   "1"
snapshotId        also in the ETag, W/"<snapshotId>"
deliveredAt       time of the server. Not part of the snapshotId
environment       id, name, type DEVELOPMENT | STAGING | PRODUCTION
audienceId        null when the request had none
flows[]
  id, projectId, name, enabled   a flow can move to another project
  enforcementMode     CONTEXT_ONLY | MONITOR | ENFORCE. A stricter one waits with its version
  publishedVersionId  for new runs. Null when the first version waits: the flow does not run
  nextVersionId       waits until every instance has it. Null when none waits
  previousVersionId   for new runs when the published one cannot be used. Null when there is none
  versionIds[]        all versions that a run can still have, newest first
```

- Send the ETag as `If-None-Match`, but only when all versions in `versionIds` are loaded. 304 means that nothing changed.
- `versionIds` only has versions with a stage in the calling service. The other three IDs can be missing there for that reason.
- Never start a run with `nextVersionId`. Load it, report it, and ask again with the new ETag. [Decision 5](decisions.md#5-new-versions-across-services) says why.
- A new mode applies at once, also to runs in progress.
- A flow that is switched off is still delivered, with `enabled` set to `false`. A flow without a setting for the caller is not delivered.

**`GET /sdk/v1/flow-versions?ids=<id>,<id>`** returns up to 100 versions, in any order. It leaves out a version that is not in the settings any more. Load the settings again when this happens.

```text
items[]
  flowVersionId, version         the ID is a UUID, the number is for people
  requires[]                     rules that an SDK has to know. Empty in 1.0
  contextPropagationEnabled
  sharesRequests
  stages[]        all stages, also those of other services
    stageKey, serviceName, name  the key is the same in every version of the flow
    storagePolicy        CLIENT | SERVER, for the whole run. SERVER or null on the last stages
    ttlMs                null on the last stages
    contextKeys          null keeps everything, [] keeps nothing
    identifier    requestMatcher, resolutionPolicy, lookupParams, indexParams
    validator     delayMinMs, delayMaxMs, repeatMin, repeatMax,
                  requestValidator, responseValidator
  connectors[]    fromStageKey, toStageKey
```

- `delayMaxMs` and `repeatMax` are null when there is no maximum.
- A stage of another service has null as `requestMatcher`, `lookupParams`, `requestValidator` and `responseValidator`. Only its own service evaluates them.
- A name in `requires` that the SDK does not know makes the version unusable, whatever else it contains.

Answers are packed with gzip when the request has `Accept-Encoding: gzip`. `delivery-examples.json` has every answer with all of its fields. It belongs to guardian-server, and the tests here read a copy.

**`POST /sdk/v1/instance-state`** tells the console how an instance is, with status 204. `Content-Type` is `application/json`, and the body is part of the signature. [Decision 39](decisions.md#39-what-an-instance-reports) says when it is sent.

```text
serverSideStorage      REDIS | null, as it is configured
versions[]             at most 200. First those that wait, then the published ones, then all others
  flowVersionId
  problem              null | NOT_LOADED | RULE_UNKNOWN | EXPRESSION_INVALID | VERSION_INVALID
                       | SETTING_UNREADABLE
  usesOlderVersion     only with a problem. true: an older version goes on, false: there is none
  monitoredByService   only when it is true: this application never enforces the flow
  unhandledStageKeys   own stages that certainly fit no handler      only for the published and
  matchedStageKeys     own stages with requests since the last report  the waiting versions
```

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

`request` has `method`, `path`, `segments`, `headers`, `query` and `body`, and `response` has `statusCode`, `headers` and `body`. `request.segments` is the path as a list, so `request.segments[1] == string(context.tripId)` compares the ID in `/trips/7/payment`. A part of a path is always a text. [Decision 6](decisions.md#6-values-in-expressions) has the details.

All three variables are maps from text to any value. An expression has at most 4,096 characters.

### What the server has already checked

A published version has exactly one first stage and at least one last stage, and every stage lies on a path between them. Only the first stage uses `INITIALIZE`. A stage may repeat exactly when it has a connector to itself. Expressions compile and have the right type.

Expressions that can never work are rejected too: unknown fields such as `request.route`, a comparison with `HEAD` or with a path that ends in a slash, and any use of the context in a version that does not propagate it.

The server only *warns* about two stages with the same matcher, about groups it cannot compare, and about a matcher that tests neither the method nor the path. The SDK must handle all of them.
