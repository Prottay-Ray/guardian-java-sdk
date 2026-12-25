# How Guardian works

This is for people who want to know what happens inside. To use the SDK, the [README](../README.md) is enough. [decisions.md](decisions.md) explains why it works this way.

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
| Storage policy | Says where the run is after a stage: `CLIENT` or `SERVER` |

## What happens to a request

1. Find the stages of this service whose `requestMatcher` matches. Without a match, the request continues untouched and without Redis.
2. Find the run: start a new one, read it from the cookie of the flow, or look it up in Redis by values in the request.
3. Check the order, timing, repetition and `requestValidator`. When the run is in Redis before or after this stage, lock it first.
4. Run the application code once. It can read and write the context.
5. Check the response, store the new state in Redis or in the cookie, and send the response.

## What the SDK relies on

guardian-server is the reference for this contract. Its README describes the signature, and `src/test/resources/hmac-vectors.json` in its repository has test vectors.

### Loading the configuration

Settings and versions are separate, because a version never changes. [Decision 4](decisions.md#4-outdated-or-broken-configuration) says when the SDK loads what.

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
