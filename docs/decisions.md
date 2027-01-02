# Decisions for the Java SDK

Why the SDK works as it does. Read the part that you want to change first: most rules here close a way around a flow, or keep an application running when something fails. A change to a decision begins in this document.

[The documentation for users](https://github.com/Prottay-Ray/guardian/tree/main/docs) says what the SDK does, and [the API for SDKs](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/sdk-api.md) what it gets from guardian-server. Neither is repeated here.

## Overview

| Decision | In short |
|---|---|
| [1. Supported platforms](#1-supported-platforms) | Java 17 or later, Spring Boot 3.5 and 4, Servlet applications |
| [2. Libraries in the core](#2-libraries-in-the-core) | The parser of Jackson 2, SLF4J and Nimbus JOSE JWT. CEL is inside the jar, under our own package names |
| [3. Startup without a configuration](#3-startup-without-a-configuration) | Start from the newest saved one, whatever the reason is. Without one, do not start |
| [4. Outdated or broken configuration](#4-outdated-or-broken-configuration) | Keep the last valid one. What is broken affects only its flow |
| [5. New versions across services](#5-new-versions-across-services) | New runs use a version when every connected instance has loaded it and can use it |
| [6. Values in expressions](#6-values-in-expressions) | An expression sees what Spring gives to the handler |
| [7. Expression errors](#7-expression-errors) | An expression that fails never counts as a match or a pass |
| [8. Monitor and context-only modes](#8-monitor-and-context-only-modes) | Runs follow what really happened. `ENFORCE` does not accept those that broke a rule before |
| [9. When a stage counts as done](#9-when-a-stage-counts-as-done) | When its response check passes. Without one, when the status is below 400 |
| [10. One request, several flows](#10-one-request-several-flows) | Every flow has to allow it. One without a run gives way only when its version shares its requests |
| [11. Flows that are switched off](#11-flows-that-are-switched-off) | Guardian ignores the flow at once |
| [12. Responses to blocked requests](#12-responses-to-blocked-requests) | A stable code with 409, 413 or 503 |
| [13. Context in application code](#13-context-in-application-code) | `FlowContext` with `put` and `get` |
| [14. Requests at the same time](#14-requests-at-the-same-time) | Reject the second one, when the run is in Redis before or after the stage |
| [15. Failure after the handler ran](#15-failure-after-the-handler-ran) | Return the response, and report an error |
| [16. Body size and streaming](#16-body-size-and-streaming) | Up to 256 KiB of a body are kept, and only when needed |
| [17. Place in the filter chain](#17-place-in-the-filter-chain) | After Spring Security |
| [18. Starting a flow again](#18-starting-a-flow-again) | One cookie for each flow. The new run replaces the old one |
| [19. Lost responses](#19-lost-responses) | What the user can do depends on the storage. After a payment, stay with `SERVER` |
| [20. Context too large](#20-context-too-large) | `put` fails at once. Context never moves to Redis on its own |
| [21. Shared keys](#21-shared-keys) | One configured key for each key ID. All others are derived from it |
| [22. Types in lookups](#22-types-in-lookups) | The number `12345` is not the text `"12345"` |
| [23. Who a run belongs to](#23-who-a-run-belongs-to) | Optional. When it is on, there is no run for everybody else |
| [24. Stage TTL](#24-stage-ttl) | Required, except on the last stages |
| [25. Environments and audiences](#25-environments-and-audiences) | Kept apart by keys, by the names in Redis, and inside each run |
| [26. Encryption of the cookie](#26-encryption-of-the-cookie) | JWE with `dir` and `A256CBC-HS512` |
| [27. Old cookies](#27-old-cookies) | A visit number lets a run enter Redis only once from each stay in the cookie |
| [28. Failures and load](#28-failures-and-load) | Short limits, a pause after failures, a limit for work, and boundaries around defects |
| [29. Coming back from another site](#29-coming-back-from-another-site) | Find the run with a lookup, or redirect to a `GET` |
| [30. Lookups](#30-lookups) | A run is found by values that the application put into the context. A guess looks like no run |
| [31. Metrics](#31-metrics) | Names of flows and stages, and never values of a request |
| [32. Health](#32-health) | Guardian never makes an application unhealthy |
| [33. Telling the application about refused requests](#33-telling-the-application-about-refused-requests) | Beans of `FlowRefusalListener`, in a thread of their own |
| [34. Many requests with the same problem in the log](#34-many-requests-with-the-same-problem-in-the-log) | 5 lines a minute for each problem, then their number |
| [35. Tests without guardian-server](#35-tests-without-guardian-server) | A module for tests, with flows from a file. Everything else is the real thing |
| [36. Publication](#36-publication) | A tag uploads it, and the owner publishes it by hand |
| [37. What stays the same in 1.x](#37-what-stays-the-same-in-1x) | Public classes, properties, codes, metrics and the flow file stay the same |
| [38. Other stores](#38-other-stores) | The rules do not know Redis, so another store needs no change to them |
| [39. What an instance reports](#39-what-an-instance-reports) | Every instance reports what does not fit |
| [40. Flows that an application only monitors](#40-flows-that-an-application-only-monitors) | `guardian.monitored-flows`, when a flow of another team blocks a service |
| [41. Switching Guardian off](#41-switching-guardian-off) | `guardian.enabled=false` and a restart |

## Configuration

### 1. Supported platforms

Java 17 or later, Spring Boot 3.5 and 4, for Servlet applications.

One starter supports both. It is compiled against Spring Boot 3.5, and every build compiles and runs its tests with both. What has another name in Spring Boot 4, such as `HealthIndicator`, exists twice. Spring Boot 3.5 gets no free updates any more, but many companies use it, and the starter does not bring it along.

**A reactive application does not start with Guardian,** and the message says why. Otherwise it would answer every request as if all were well, although nobody checks its flows. An application without a web server gets a `FlowContext` that is always empty, and nothing else.

#### Java 11 and Spring Boot 2.7

They come when a team needs them. Spring Boot 2.7 uses `javax.servlet`, so it needs a starter of its own. Three things are fixed, because Maven Central never forgets a name and 1.x cannot take anything back:

- **The names are `guardian-spring-boot-starter-javax` and `guardian-spring-boot-starter-test-javax`.** The suffix names the real difference and never a version: with `boot3` in the name, people on Spring Boot 4 would think that it is not for them.
- **There is only one core,** compiled for Java 11 then. A flow can cross an old and a new service, and both have to read the same cookies and decide in the same way.
- **The public API needs nothing newer than Java 11.** The build compiles it for Java 11 and fails otherwise. So a public type is never a record.

### 2. Libraries in the core

An SDK shares the classpath of the application. Every library that it brings along can clash with the version that the application needs. So `guardian-core` depends only on:

- **`jackson-core` 2, the parser without `databind`.** Spring Boot 3.5 and 4 both manage its version. With `databind`, Spring Boot 4 could choose Jackson 2 for the JSON of the application. Jackson 3 does not start with older releases of Spring Boot 3.5, because it needs newer annotations. The price is that the core maps the configuration by hand.
- **SLF4J.**
- **Nimbus JOSE JWT** for the [encrypted cookie](#26-encryption-of-the-cookie), instead of our own cryptography. It is the oldest version without a known vulnerability, so that an application can use a newer one.

HTTP and HMAC come from the JDK.

**CEL is part of the jar, under Guardian's own package names,** with everything that it needs. Generated Protobuf code does not run on an older library: CEL 0.16.0 fails with every Protobuf before 4.36, and with Guava before 31. As a normal dependency, it would break every application that uses gRPC with an older release.

- This makes the jar about 8 MB large. Do not cut classes out of these libraries to save some of it: Protobuf and Guava load some by name, and a missing one would only show in a running application.
- `META-INF/THIRD-PARTY-NOTICES.txt` lists the bundled libraries. Scanners that read package names do not see them, so our own scan covers them through the lock files.

**Redis is reached with [Lettuce](https://github.com/redis/lettuce), as an optional dependency of the starter,** and not with Spring Data Redis. The starter of the latter gives the application a Redis connection of its own to `localhost`, and an application that needs no Redis would then report that it is down.

**JSpecify is not a dependency,** although the public API uses its annotations. Applications compile and run without them.

### 3. Startup without a configuration

Without a configuration, the SDK does not know which requests are protected. So the first one is loaded before the application accepts requests:

1. Load it from guardian-server. Problems that can pass, such as a timeout, are tried again until `guardian.configuration.startup-timeout` is over, or for 10 seconds when there is a saved configuration. A refused credential is not tried again.
2. If the server gives none, use the saved configuration, and log an error with its age and the reason.
3. Otherwise the application does not start, and the message says what to change. `guardian.configuration.required=false` lets it start all the same, and requests pass unchecked until the first load succeeds.

**The saved configuration counts whatever the reason is, also for a refused credential.** Running instances keep their flows then anyway, so stopping the start would only make the next deployment fail. The usual reasons are mistakes, such as a rotated secret or a wrong clock, and Guardian must never be the reason why an application is down. The cost: an application with a revoked credential goes on with old flows.

**The pauses between the attempts have a random part,** so that thousands of instances that start together do not come back together. They are about 0.5, 1, 2, 4 and then always 5 seconds, each between half and one and a half times as long. `Retry-After` is ignored on purpose: the server says the same to everybody, so it spreads nobody, and a proxy could send any value.

**Why 10 seconds with a saved configuration:** enough for a short restart of guardian-server, and waiting longer only delays a deployment. An attempt that has begun goes on, because its flows may be about to arrive.

**Where it is saved:** in `guardian.configuration.file`, in the Redis for runs, or in both. Guardian uses the newest copy that it can read, so one of the two can be missing or damaged. Only a complete configuration is saved, with all versions that runs can still have.

**The flows of another environment never come unnoticed.** Environments can share a Redis, and by mistake even a key. Only a credential says for certain which environment an application belongs to. So each copy has the ID of the credential that got it, and Redis knows the environment of each credential that saved there:

| The credential of this application | What is used |
|---|---|
| Is known | Only copies of its environment |
| Is new, and all copies that its keys can read are from one environment | These. The error in the log names the environment, and asks to check it |
| Is new, and its keys can read copies of several environments | None, because each choice could be wrong |

The name of the copy in Redis has the service and the audience, and not the credential. Otherwise nobody could replace a credential while guardian-server is down.

**A copy has an HMAC** with a [derived key](#21-shared-keys), because nobody may change what is enforced. It covers the service, the environment and the audience. Somebody who can write to the file or to Redis can still put back an older copy. So its age is reported, and it is only used at startup.

**A copy names its format.** Change the number whenever the SDK reads a delivered field differently. Otherwise a renamed field would be missing in an older copy without a word. For the same reason, a version without `contextKeys` cannot be used: a missing list would mean to keep every value.

### 4. Outdated or broken configuration

**When a refresh fails, the last valid configuration stays in use, without a time limit.** Health and metrics show its age.

**An instance asks for changes every 24 to 30 seconds.** The pause is random, stays the same for one instance, and counts from the end of the last refresh. So instances that started together drift apart, and do so again after an outage. After a change, the instance asks once more within a second, with the new `If-None-Match`, because this tells the server who has the change.

**An answer is used as a whole or not at all.** An unknown `contractVersion`, or a flow whose ID cannot be read, rejects all of it. An answer may have 64 MB when it is unpacked, so that it cannot fill the memory of the application.

**A version that cannot be used affects only its flow.** New runs use the first of these that works:

1. The version before it, as the server names it.
2. The version that new runs of this instance used last.
3. The newest older version that a run can still have. So a restart changes nothing.

**What `ENFORCE` cannot check does not pass.** guardian-server promises that `stageKey`, `name`, `serviceName` and `requestMatcher` keep their meaning in all of 1.x. So Guardian knows which requests are stages, also in a version that it cannot use:

| What can be read | Requests for a stage of this service, in `ENFORCE` |
|---|---|
| An older version can be used | Are checked with its rules |
| Only which requests are its stages | 503 `FLOW_UNAVAILABLE` |
| Not even that, for at least one stage | Pass for this stage, because blocking all requests of the application would be worse. 503 for all others |

- A run that already has the unusable version gets 503. Guardian never takes the rules of another version for it.
- Such a flow never leaves a request to another one, because nobody knows whether the version shares its requests.
- A stage that is new in the unusable version is not protected while an older version goes on, because that one does not know it.

**A version can need rules that this SDK does not know.** It names them in `requires`, and an unknown name makes the version unusable. Otherwise an older SDK would ignore a field, and enforce something else than the console shows.

**One service may be able to use a version that another one cannot,** because each compiles only its own expressions. This mostly means that one has an older SDK. The service with the first stage decides which version a run gets, and the other one answers 503 until its SDK is updated. Services do not agree on a version among themselves.

**A stage that needs Redis, without Redis being configured,** answers 503 in `ENFORCE`, and the log names the missing properties. New runs do not fall back to an older version then, because the mistake is in this application and not in the version.

#### A setting that cannot be read

This happens when a newer guardian-server sends something unknown, such as a new mode. It must not reject the whole answer, because nobody could then switch off another flow in an emergency.

- **The flow keeps its last setting that could be read.** It is part of the saved configuration too.
- **Without such a setting, the flow is not enforced.** Nobody knows whether it is switched on, and enforcing a flow that nobody wants enforced would be worse.
- After a start with a saved configuration, the first request has no `If-None-Match`. Otherwise an application whose SDK was just updated would go on with the old setting, because "nothing changed".

**Rejected:** applying the parts that can be read, such as `enabled: false`. An unknown field could change what they mean.

#### Which versions are loaded when

A run can last 30 days, so a flow that changes often has many versions in use. A version never changes, so each one is loaded once.

| Versions | Loaded |
|---|---|
| The published one, the one that waits, and the one before the published one | Before the application starts, and with every change |
| Older ones, which only runs in progress have | In the background, at a random moment in the first 10 seconds after the start |

- **No request waits.** One whose run has a version that is not there yet gets 503 `FLOW_UNAVAILABLE`, and the older versions are loaded at once.
- In these seconds, a stage that only older versions have passes unchecked. The published version has already given up its protection, so this is better than a longer start.
- `If-None-Match` is only sent when all versions are there, because guardian-server uses it to see which instances are up to date.

Expressions with the same text are compiled once and shared. **Rejected:** compiling older versions when a request needs them. The first request would wait for the compiler.

### 5. New versions across services

A flow can span services. If one starts a run on a new version before the next one has loaded it, the next one cannot check that run. So **a new version waits until every connected instance has loaded it and can use it.** guardian-server decides when that is, and every answer says which version new runs use and which one waits. A fixed delay after the publication cannot replace this: an instance that could not reach the server in that time would not have the version, and nobody would notice.

**For a version that waits, an instance does this:**

1. It loads the version with the next refresh, and reports whether it can use it ([decision 39](#39-what-an-instance-reports)).
2. It asks once more within a second, so that the server knows that the version is there. This happens once for each change, so a proxy that removes the header causes no loop.
3. It [asks more often](#asking-more-often-while-a-version-waits) until the version starts.

A version that waits changes nothing for requests. Only a run that already has it is checked with it, because another instance has started that run. Such a run also makes the instance refresh within 5 seconds, because the version must have started somewhere.

**Instances switch up to 5 seconds apart,** and do not have to agree on a moment:

| A request in this time | What happens |
|---|---|
| Has a run of the version before | The run keeps its version |
| Has a run of the new version, at an instance that has not switched | Is checked with the new version, which every instance has loaded |
| Has a run of the version before, at a stage that only the new version has | Passes at an instance that has not switched, and gets `FLOW_RUN_NOT_FOUND` at one that has |
| Belongs to the first version of a flow, at an instance that has not switched | Passes without a check, and the run does not move on. [This needs `MONITOR`](#the-first-version-of-a-flow) |

**A request that is a stage in the version for new runs never passes unchecked,** also when its run has an older version that does not know this stage. Otherwise somebody could keep a run from before a publication, and use the endpoint that was just protected. The cost: a publication that adds a stage can block users in the middle of a flow.

**Somebody can start a version anyway** in the console, for example when one instance hangs. A run can then reach an instance that does not have its version. In `ENFORCE` it gets 503, and the instance refreshes at once.

**A version that does not exist any more,** for example after guardian-server got an older database back, counts as a missing run, because no retry will help. Guardian can tell the two apart by time: when a run started more than 5 seconds before the last successful refresh began, that refresh would have named its version.

#### Asking more often while a version waits

Somebody who tries a request when the console says "started" has to see it blocked, and must not think that Guardian is broken.

| Rule | Reason |
|---|---|
| A pause of 3 to 5 seconds, a new random one each time | guardian-server looks every 2 seconds whether a version can start. Shorter pauses would save little time |
| For 5 minutes, counted from when this instance first saw the version | After that, mostly somebody has to do something. A change to another flow does not start the time again |
| Only for a version that this instance can use | The others do not start before the application or the version changes |
| Not after a refresh or a report that failed | A server that has too much to do gets the usual pause |
| Never more than one early refresh is planned, and every refresh replaces it | Otherwise the reasons for a refresh would add up |

**Rejected:** a request that the server only answers when something changes. Every instance would hold a connection and a thread there. **Rejected:** always asking this often. It costs seven times as many requests on every day without a publication.

#### The first version of a flow

**It belongs in `MONITOR`.** In `ENFORCE`, it blocks people who did nothing wrong, because they are in the middle of the flow when it starts:

- Somebody did the first step before the start, or at an instance that has not switched. They have no run, so their second step is refused.
- Somebody did the first step at an instance that has switched, and the second one at an instance that has not. The second step passes without a check, and the run does not move on. The third step is then out of order.

`MONITOR` reports these people as "would block" and lets them pass, for as long as the time limits of the stages allow somebody to be in the middle. Letting an instance that has not switched continue such a run would only solve the second case.

## Rules of a flow

### 6. Values in expressions

**An expression sees what Spring gives to the handler.** Every difference between the two is a way around the checks.

| Value | Rule |
|---|---|
| `method` | Upper case. `HEAD` appears as `GET`, because Spring serves it with the handler for `GET` |
| `path` | Without the context path and the query. Percent-encoding is decoded and path parameters such as `;a=b` are removed, one segment at a time. Repeated slashes count as one, and a trailing slash is removed. An encoded slash stays `%2F`. **A path with `.` or `..` is an expression error** |
| `segments` | The parts of `path` as a list of texts. `/` is an empty list. A part that is not there is an expression error |
| `headers` | Names in lower case, values as text. Repeated headers are joined with `, ` |
| `query` | Text. All parameters that `@RequestParam` reads: the query string, and the fields of a form or multipart body. Repeated ones are joined with a comma, as Spring does for a `String` |
| `body` | JSON as it is, with objects as maps. A form as a map with the same values as `query`. No body is an empty map |
| Numbers | JSON integers become 64-bit integers, others become doubles. An integer beyond 64 bits is an expression error |

- **A body that cannot be read is an error, and not an empty map,** as soon as an expression reads it: another content type such as multipart, invalid JSON, more than one JSON value, or duplicate names. Otherwise somebody could skip a stage that is matched by its body, by sending another content type.
- **No body is an empty map,** because `has(request.body.id)` is then `false` and not an error. The forms in the console produce such checks.
- **A path with `..` is an error,** because Tomcat follows it when it looks for a servlet and Spring does not when it looks for a handler. Nobody can say in the filter which handler comes.
- **There is no `request.route`,** because the filter runs before Spring selects the handler.

`PathAttackTest`, `PathVariableAttackTest` and `BodyAttackTest` send the requests that could get around these rules to a real server. `path-examples.json` says how paths are read, for both sides.

**Reading must not change the request,** in every mode. Guardian reads the fields of a form itself and keeps its bytes. A server would use up the body, and a webhook that checks a signature over it would find nothing. Exceptions are multipart bodies, and forms that are larger than `guardian.body.max-request-size` or come in chunks: when an expression reads one, a handler can still ask for its fields and parts, but not for its bytes. When a body breaks off, the handler gets what arrived and then the same error.

**What stays with the application:** Spring accepts `"5"` and `5.7` for a `Long`, but an expression sees text and a double. This rejects too much and never too little. Applications that ignore upper and lower case in paths or JSON names, or give a field several names, have to consider this in their expressions.

### 7. Expression errors

CEL reports an error when a request lacks a value that the expression reads. It never counts as success.

| Expression | On an error |
|---|---|
| `requestMatcher` | `ENFORCE` blocks the request, and `MONITOR` reports it. In `CONTEXT_ONLY`, the flow is left out and the run stays where it is |
| `requestValidator` | A violation |
| `responseValidator` | The stage is not done |
| `lookupParams` | No run found |
| `indexParams` | The run moves on without an index, and the error is reported |

**One matcher that fails is enough,** although another stage matches, because nobody knows then which stage the request is. All matchers of one version for this service have to work: the version of the run, or the one for new runs when there is none. A matcher that fails only in another version changes nothing. Otherwise a mistake that a new version corrects would block requests until the last run of the old version has ended.

A matcher that tests the method or the path cannot block unrelated requests, because in CEL `false && <error>` is `false`, in either order.

**The log names the part of a check that failed,** with its text from the console and never a value of the request. It also says in words that a text was mixed with a number, because the name of the error in CEL tells nobody. Only request and response checks have this: matchers are false for almost every request.

### 8. Monitor and context-only modes

| Mode | Checks | Blocks | Run moves on |
|---|---|---|---|
| `ENFORCE` | Yes | Yes | Only when everything passes |
| `MONITOR` | Yes | No | Always, to the stage that really happened |
| `CONTEXT_ONLY` | No | No | Always, to the stage that really happened |

**In `MONITOR` and `CONTEXT_ONLY`, Guardian never changes the response, also not when Guardian itself fails.** A slow Redis can delay a request by the short limits of [decision 28](#28-failures-and-load).

**`MONITOR` reports each violation once and moves the run on.** If the run stayed where it was, one skipped stage would make all later stages report violations too. This would hide the cause, and nobody could decide when to enforce. When there is no run or more than one, this is reported and nothing changes. An old cookie counts as no run here too, and never brings a run back into Redis.

**`ENFORCE` blocks a run that broke a rule in `MONITOR`, or moved on in `CONTEXT_ONLY`.** Otherwise somebody could pay 1 instead of 40 in `MONITOR`, and confirm the booking after the change to `ENFORCE`.

- **The run has a mark,** in the cookie and in Redis. It gets one when a stage counts that `ENFORCE` would have blocked, and with every stage in `CONTEXT_ONLY`. Nothing removes it: no later stage, storage or mode.
- It has its own reason, `before_enforce`, so that an operator can tell these users from those who break a rule at this moment.
- A new start gives a run without a mark. In `MONITOR` and `CONTEXT_ONLY`, a first stage that has a connector from the stage before goes on with the old run and its mark.
- **A value that does not fit also gives a mark.** In `MONITOR`, `put` leaves it out, and the run keeps the older value, such as an earlier price. In `ENFORCE`, the handler would have failed.
- In `MONITOR`, the mark is not reported again.

A mode applies at once, also to runs in progress. With context propagation off, `context` is always empty, `put` has no effect, and lookups cannot work.

### 9. When a stage counts as done

- With a `responseValidator`, it alone decides whether the stage is done. Without one, a status below 400 means done.
- An exception from the handler never means done.
- When the stage is not done, the client receives the original response and the run stays where it was, so the client can try again.

A failed response check is not a violation: a declined payment is a normal outcome. **Rejected:** replacing the response with an error. It hides the real result from the client without undoing it.

### 10. One request, several flows

A request can be a stage of several flows, such as `POST /payments` of a hotel flow and of a tour flow. Each of them checks it. The question is what a flow says when the user is not in it.

**A flow without a run blocks the request, unless somebody has decided that it shares its requests.** If any other flow with a run were enough, publishing a second flow with the same request, by another team or by mistake, would open the first one to everybody who starts the second.

- **A flow that has a run always checks the request itself,** also when it shares. This includes a run that does not fit, for example one of an older version that does not have this stage.
- **A flow without a run gives way only when both are true:**
  - The version that new runs use has `sharesRequests`.
  - Another flow **stands in** for it: one of the same project that is on, is in `ENFORCE`, allows the request, and has a run from **before** this request.
- **Starting a run does not count,** because anybody can start one. Two flows that both share and both have no run block together, so they can never excuse each other.
- **Only a flow in `ENFORCE` stands in.** Otherwise anybody could walk through a flow that nothing enforces to get past one that is enforced.
- **The flow that stands in does not need `sharesRequests`.** The setting says what a flow gives up, and not what it takes.
- **The project counts,** because people who can change one flow of a project can change the others too.

A finished or expired run counts as no run. So do an old cookie, a cookie that cannot be read, and a run of another user. `sharing-examples.json` has all cases, and an SDK in another language can run them too.

**`MONITOR` reports what would be blocked if this flow were enforced and all others stayed as they are.** So two flows that share a request and are both in `MONITOR` report `would_block` for each other's users. A flow that leaves a request to another one says nothing about it, neither in the log nor in the metrics.

The handler runs once. Runs with server-side storage are locked in the order of their flow IDs, so that two requests cannot wait for each other. They are saved one after another: if one fails, the others stay saved and the failure is reported.

### 11. Flows that are switched off

Guardian ignores such a flow from the next refresh on, also for runs in progress. This makes the switch in the console an emergency stop. **Rejected:** only preventing new runs. A faulty flow would keep blocking until they expire.

## Requests

### 12. Responses to blocked requests

`application/problem+json` with a stable `code`. It names no flow, stage or expression. [Answer blocked requests](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/blocked-requests.md) lists the codes, and says how an application replaces the response. A cookie that was changed, has expired or comes from elsewhere always gets `FLOW_RUN_NOT_FOUND`, and only the log has the reason.

**A step that is already done has its own code, `FLOW_RUN_OUTDATED`.** With "not found, start again", a customer whose response got lost would pay twice.

- **Only the answer is different, never the decision.** It counts as no run.
- **Only when it is certain:** the marker of [decision 27](#27-old-cookies) has a higher visit number than the cookie. When the marker is gone, nobody knows, and the answer is `FLOW_RUN_NOT_FOUND`.
- **It tells nobody anything new.** Whoever has the cookie of a run may know that it moved on. The owner is checked before, and a lookup never gives this code. When one flow has an outdated run and the lookup of another is refused, the answer is `FLOW_RUN_OUTDATED` whether the lookup found a run or not, so it does not help with guessing.
- **It does not cover a run that was in Redis before its last stage.** That run is deleted at its end, so "done", "expired" and "lost" look the same. So the text of `FLOW_RUN_NOT_FOUND` names all of these cases.

### 13. Context in application code

An injectable `FlowContext` with `put`, `get` and `runs`.

- `put` applies to every run of the request.
- `get` returns a value when all runs of the request agree on it, and fails when they differ. When enforced flows and others apply, only the enforced ones count.
- **In `MONITOR` and `CONTEXT_ONLY`, `put` never throws.** A value that is not allowed or does not fit is left out, and an error in the log says so.
- **Numbers keep their value.** A decimal number that a double cannot hold exactly is refused, and so are other types such as `UUID` or a date. The message says to store a text.
- It works on the request thread only. `put` fails after the response is on its way, because the value could not be kept.
- For a request that no flow covers, and with `guardian.enabled=false`, `put` has no effect and `get` returns nothing, so the same code works without Guardian.

### 14. Requests at the same time

A lock exists only when the run is in Redis before or after the stage.

| Run before → after the stage | Two requests at the same time |
|---|---|
| `CLIENT` → `CLIENT`, or `CLIENT` → last stage without `SERVER` | Both can pass. Redis is not used, and nothing else could notice |
| All others | The second one is rejected at once with `FLOW_RUN_BUSY` |

- The lock is held while the handler runs, for 30 seconds at a time with a renewal every 10 seconds, and for one hour at most. When saving, one Lua script checks the owner of the lock, the revision and the [visit number](#27-old-cookies).
- **Everything that needs no Redis is checked before the lock is taken:** the cookie, the connector, timing and the request check. So a request that would be rejected anyway writes nothing.
- **A run that moves to Redis is locked before the handler,** also when it begins there. This proves that Redis accepts writes before the handler does something that cannot be saved.
- When Redis locks a run but its answer comes too late, the request is blocked, and Guardian tries to end this lock at once.

**Rejected:** letting the second request wait. After a double click it would be rejected anyway, because the stage is already done.

The lock does not make business logic run exactly once. If an instance stops between the handler and saving, the stage can be repeated, so applications that call external systems need idempotency keys of their own.

### 15. Failure after the handler ran

The payment went through, and then Redis fails before Guardian saves the run. The client gets the original response, the run stays where it was, and an error is reported. **Rejected:** returning an error. A client is likely to retry on one, which can charge the customer twice. That is worse than a flow that has to be started again.

- **Saving is tried once more,** because Redis may have saved the run although it did not answer in time. The script recognises its own first attempt and answers with success. For this, the lock keeps the name of its last owner for 5 seconds.
- **The script begins with a delete.** After that, Redis accepts the rest of it even when its memory is full.

### 16. Body size and streaming

- **A request body is read only when an expression needs it,** up to `guardian.body.max-request-size`. In `ENFORCE`, a larger one gets 413. What a response check reads of it is read before the handler, because the handler uses the body up.
- **The response of a protected request is held back,** because the cookie has to be sent before the body. One that is larger than `guardian.body.max-response-size` is decided when it reaches the limit, and if the response check reads `response.body`, the stage is not done.
- **Server-sent events and `application/x-ndjson` are decided at their first part.** Otherwise they would never arrive, in `MONITOR` too.
- Both limits are 256 KiB, because the cost of an expression grows with the size of the body ([decision 28](#28-failures-and-load)).

**Handlers that answer on another thread.** The response of a server is not made for two threads. While a handler completes on another thread, the request thread can still be in the filters outside of Guardian, where Spring Security adds its headers. Two threads that add a header at the same moment can lose or damage one. So Guardian adds its cookies only when no other filter is at work:

| Moment | What Guardian does |
|---|---|
| `complete()` while the request thread is in the application or in a filter | The request thread sends the response, as soon as it leaves them. Nobody waits |
| `complete()` afterwards | The calling thread does it |
| The first event, or more than fits into memory, while the request thread is in a filter outside of Guardian | The writing thread waits until it has left, at most 5 seconds |
| The same while the request thread is still in the application | The writing thread goes on, because the request thread may wait for it |

A first filter with the highest precedence, `FirstFilter`, notices when all others are done. In the last row, a filter behind Guardian can still damage a header, but it already races with the thread that sends the response without Guardian. Another filter outside of the first one is not covered either.

**Rejected:** coming back with a dispatch to add the cookies. All filters would run once more, and many applications find their user in one that does not run then. Spring Security would answer 403 after the handler has done its work.

### 17. Place in the filter chain

After Spring Security. So requests that are not allowed anyway never reach Guardian, and the signed-in user is known.

## Runs and cookies

### 18. Starting a flow again

A user double-clicks, reloads, or opens a second tab, and every start creates a run. Each flow has its own cookie, `__Host-guardian-{flow_id}`, and a new run replaces the older one in it. So parallel responses of different flows cannot overwrite each other. A replaced run in Redis stays there until it expires, so a webhook still finds it.

- The flow ID is also inside the encrypted content, and a cookie under the name of another flow is refused.
- **`guardian.cookie.domain` changes the prefix to `__Secure-`,** because browsers accept `__Host-` only without a domain. It is not the default: every host below this domain can then set the cookie too, for example one with a run of its own.
- **A reference to a run in Redis lives longer than the next stage needs,** because a webhook can move the run on without the browser. The browser keeps it for the longest way through the remaining `SERVER` stages.

**The cost:** with two bookings in two tabs, only the newer one can continue. **Rejected:** keeping several runs and choosing the one whose `requestValidator` passes. Flows that compare nothing like a booking ID would fail after every double click.

### 19. Lost responses

The stage succeeded, but the browser never received the new cookie.

| Run before → after | What the user can do |
|---|---|
| `CLIENT` → `CLIENT` | Repeat the stage. The cookie before it still works |
| `SERVER` → `SERVER` | Continue. The reference still names the run, and Redis knows its state |
| `CLIENT` → `SERVER` | Start again. The old cookie is worthless, and must be. A later stage with a lookup also finds the run |
| `SERVER` → `CLIENT` | Start again. The run was only in the lost cookie. So after a payment, the run should stay in `SERVER` |

**A reference has the run ID, the flow version and the start of the run, and no revision.** With a revision, the next request of the browser would be rejected after a webhook has moved the run on. Nothing is lost without it, because a reference always means the current state in Redis.

### 20. Context too large

**`put` fails at once when the values that the stage keeps do not fit.** Context is never cut off, and never moves to Redis on its own. Otherwise an attacker could fill Redis with long values.

| Storage after the stage | Limit |
|---|---|
| `CLIENT` | 3,800 characters for the name and value of the cookie, which leaves about 2,500 bytes of JSON. Browsers accept 4,096 with the attributes |
| `SERVER` | `guardian.redis.max-context-size` |

**All cookies together** have a limit too. A web server refuses a request whose headers are too long before any filter runs, Tomcat from 8 KB on. Every request of that user then fails, and Guardian cannot repair it. An application that a user cannot reach any more is far worse than a flow that has to be started again. So before a cookie is set, `guardian.cookie.max-total-size` and `guardian.cookie.max-request-headers-size` apply, in every mode:

1. When the new cookie does not fit, the response removes the cookies of other flows, the largest first, until it does.
2. When it still does not fit, it is not set, and the old one of this flow is removed.

**Rejected:** letting `put` fail in this case. It would depend on what else the user did in the last 24 hours, so no developer would see it in a test.

### 21. Shared keys

All services of a flow need the same key within an environment. It must not be the HMAC secret of a service. [Replace the key](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/replace-the-key.md) has the steps of a rotation, and the metric `guardian_keys` says when each one is complete.

**The configured key is never used directly.** HKDF-SHA-512 (RFC 5869) derives a key for each purpose: `cookie`, `run`, `index`, `configuration` and `fingerprint`. Java 17 has no HKDF, so it is written with the HMAC of the JDK. None of this can change, or every cookie becomes unreadable:

| Input of HKDF | Value |
|---|---|
| Salt | The text `guardian-java-sdk/1` |
| Info | The purpose and the environment ID as text, each after its length, then a byte that says whether there is an audience, and the audience after its length. So two different combinations never give the same input |
| Length | 64 bytes for `cookie` and `run`, 32 for `index` and `configuration`, 6 for `fingerprint` |

A cookie names its key ID, and only this key is tried. A lookup asks for the hash of every accepted key.

**A key that is not random stops the start,** with a message that does not contain it: one with fewer than 16 different bytes, one that counts in equal steps, or one of only printable characters, which somebody typed. A random key fails these checks with a probability of about 2⁻⁴⁶. The same holds for a key that is used twice or equals `guardian.credential-secret`, and for a missing key, because a flow that needs one can be published at any time.

**Different keys in two services** look like an attack, because each finds the cookies of the other unreadable. So the log at the start and the metric show a fingerprint of each key, which reveals nothing about it.

### 22. Types in lookups

Types are compared strictly, as in CEL: the number `12345` does not match the text `"12345"`. An expression converts explicitly, as in `string(context.bookingId)`. Integers of all Java types are equal. Null, doubles and nested values are not allowed.

One missing value makes the whole expression an error, also for its other groups.

### 23. Who a run belongs to

An encrypted cookie does not prove who the user is, so a stolen one works for somebody else. An application can turn on that runs belong to their users, with `guardian.run.owner=authenticated-user` or a `RunOwnerProvider` bean. The rules are the same for both, and for both storages:

| The run belongs to | The request comes from | With the cookie | Through a lookup |
|---|---|---|---|
| Nobody | Nobody | Allowed, stays with nobody | Allowed, stays with nobody |
| Nobody | A | Allowed, belongs to A when the stage is done | Allowed, stays with nobody |
| A | A | Allowed | Allowed |
| A | B | No run | No run |
| A | Nobody | No run | Allowed |

- **A run takes the first user whose stage is done,** so a user can sign in halfway.
- **A lookup never gives a run to anybody.** Otherwise somebody who guesses a value could take the run away from its user.
- **A lookup without a user is allowed,** because a webhook has none. A signed-in user who finds the run of somebody else either guessed the value or received it, and neither makes it their run.
- **"No run" is the whole answer,** also while a request of the owner is being handled. Metrics, listeners and the log have the reason `OWNER`, and never the name.
- **It holds in every mode,** because the owner decides which run a request belongs to, and not whether a stage may follow. In `MONITOR` and `CONTEXT_ONLY`, B is never blocked, does not see the context of A and does not move the run.
- **When the provider fails,** the flow is `UNAVAILABLE`, because "nobody" would be a guess.

**The run has the first 16 bytes of the SHA-256 of the name,** compared in constant time. The name itself would need more room in the cookie.

**Instances without the setting keep the owner of a run unchanged and let everybody use it,** and their log warns once for each flow. Refusing such runs would throw users out of their flows in every deployment that turns the setting on.

**The start fails when the filter of Spring Security is missing, switched off, or not before the one of Guardian.** Otherwise everybody would be nobody. The owner is read once, before the handler. Reading it afterwards would let the login request itself take the run, but handlers that change the user for other reasons would then give runs away. The session ID cannot be the owner, because it changes when a user signs in.

**Accepted:** the owner of a run in Redis is only known after it was locked. Somebody with a stolen cookie can make the real user see `FLOW_RUN_BUSY` for a moment.

### 24. Stage TTL

The TTL is required on every stage except the last ones, so that every run expires.

- **A run ends at the latest 30 days after it started,** whatever its stages say. Otherwise a loop could renew a run for years, and every instance would have to keep every old version of a flow. The number is fixed, because all services have to agree on it.
- **A run stays in a cookie for 24 hours at most,** and no stage renews this time. [Decision 27](#27-old-cookies) makes it shorter where the flow allows it.
- For a run in Redis, the clock of Redis counts. For a run in a cookie, the one of the instance does, and the clocks of instances can differ. The expiry of every run tolerates 5 seconds in the favour of the user.
- **The earliest and latest time of a stage tolerate 5 seconds only when the run was in the cookie before it.** After a `SERVER` stage they are exact, because only one clock counts. So a minimum of up to 5 seconds has no effect after a `CLIENT` stage.
- When the clock of Redis goes back, for example after a failover, no time has passed.

### 25. Environments and audiences

A staging cookie must not work in production, and two teams that share a staging environment must not find each other's runs.

- Different keys in every environment make a cookie or an index value from another one useless.
- Every key in Redis starts with the environment ID, which guardian-server delivers, and the audience ID.
- Both are also in the run. If they do not match the instance, there is no run.

So a run cannot continue on an instance with another audience ID. When a flow spans several services, a team needs its own instance of each.

### 26. Encryption of the cookie

With `CLIENT`, the cookie is the only place of a run, so everything depends on it. It is a JWE (RFC 7516) with `"alg":"dir"` and `"enc":"A256CBC-HS512"`, made and read by Nimbus JOSE JWT.

| | `dir` + `A256GCM` | `A256KW` + `A256GCM` | **`dir` + `A256CBC-HS512`** |
|---|---|---|---|
| Limit for one key | 2³² cookies, which are 100 per second for 16 months | None that matters | None that matters |
| After a repeated random value | The key for forging cookies is lost | The same, but only for one cookie | Only shows whether two cookies begin the same |

So it forgives the most mistakes, for example when a virtual machine is copied together with the state of its random number generator. It is also the fastest of the three. The known attacks on CBC need a system that decrypts before it authenticates, and this standard authenticates first.

**Rules for reading:**

- **Our code fixes the algorithm.** The header must be exactly the one that we write, apart from the key ID. Anything else is refused before decryption, also `zip`: compression would reveal something about the content through its length.
- **Only one spelling is accepted.** Base64URL has unused bits at the end of a part, so a few cookies with one changed character mean the same bytes. A cookie that is not exactly what we would write is refused.
- A cookie longer than 3,800 characters is refused before it is decoded.
- The content has to name the format, the flow, the environment and the audience, and they have to fit.
- All failures give the same answer, and none of them reads Redis.

**A run in Redis is encrypted in the same way,** with a key of its own, so a value from Redis is no valid cookie. Whoever can read Redis or a backup of it sees no values of users, and whoever can write to it cannot make up a run, but can put back an older state.

### 27. Old cookies

Nobody can stop a browser from sending an old cookie again. The rule is: **a stage counts exactly once in a run when the run is in Redis before or after it.**

**Comparing revisions is not enough.** A marker in Redis with the last revision, which refuses cookies with a lower one, fails in two ways:

| Attack | Why it works |
|---|---|
| *Create* → *Change* (both `CLIENT`, *Change* can repeat) → *Pay* (`SERVER`) → *Verify* (`CLIENT`). Take the cookie from before *Pay*, repeat *Change* with it, and pay again | Each repetition raises the revision of the old cookie, until it is higher than the marker |
| Send the old cookie to a slow `CLIENT` stage. While its handler runs, the marker expires. Then pay again with the new cookie | The time of the handler is not in the sum of the TTLs |

**So Guardian counts the visits to Redis, and every stay in the cookie has a fixed end:**

- A run has a **visit number**. It starts at 0 and rises by one each time the run moves from the cookie to Redis. A cookie contains the number at the time it was written.
- A **stay in the cookie** begins when the run starts with `CLIENT` or moves from Redis to the cookie. Its end is fixed at that moment and copied into every later cookie of the stay: the longest way through the `CLIENT` stages from there, added up from their TTLs, and at most 24 hours. A loop counts as 24 hours.
- The **marker** has the visit number. It is written together with the run when it enters Redis, and not when it leaves, because a run that expires in Redis could not leave one behind. It is renewed whenever the run is saved in Redis or leaves it. It expires at the end of the latest stay or with the run, whichever is later. All decisions use the clock of Redis.

A run may move to Redis only when both are true:

1. The stay in the cookie has not ended, on the clock of Redis.
2. The marker has the same visit number as the cookie. No marker counts as 0.

Both are checked before the handler, together with taking the lock. The script that saves checks only the lock and the second rule again, so a payment that took longer than the rest of the stay is still saved. Renewing the lock also keeps the marker.

**Why this is enough:** all cookies of a stay have the same visit number and the same end. The first one that enters Redis raises the number, so no other one can follow. The marker stays until the stay has ended, and after that rule 1 refuses them. A cookie from after Redis has at least the number 1. When its marker is missing, Redis has lost data, and the cookie is refused.

`OldCookieSearchTest` runs the real scripts and searches through random flows for an order of requests that breaks this, with slow handlers, hanging instances, different clocks and lost answers. Without one of the rules, it finds an attack within seconds. This is strong evidence and not a proof.

**A last stage can use `SERVER` too.** Its success then leaves only the marker, as if the run had moved to Redis and ended there at once. So it counts exactly once, although the run was never in Redis. When all stages after a `CLIENT` stage use `SERVER`, only one of them can be taken, because all need the same visit number.

**What the rule does not say:**

| Situation | Advice |
|---|---|
| **An old cookie has old values.** Somebody adds the price to the context, changes the basket, and pays with the cookie from before. The payment counts once, but with the old price | The payment uses the price of the application, or the stage that sets the price uses `SERVER` |
| **An old cookie can take another branch.** *Create* leads to *Pay* (`SERVER`) and to *Cancel*. With `SERVER` only on *Pay*, somebody can do both | Every branch uses `SERVER`, or the stage before them does |
| **Limits do not hold against old cookies in `CLIENT`,** such as `repeat_max` and `delay_min_ms` | A stage that checks a code or sends a message uses `SERVER` |
| **The rule counts successes in one run.** A new run can pay again, and so can a request whose success could not be saved | Business rules and idempotency keys stay with the application |
| **Redis can forget,** after a restart without saved data, a failover that lost the last writes, or evicted keys. An old cookie then works again until its stay ends, and two requests can both get the lock | The `noeviction` policy, persistence and a replica |

### 28. Failures and load

Guardian must never be the reason why an application is down.

| What fails | Requests of a flow that need it |
|---|---|
| guardian-server | Go on with the last flows ([decision 4](#4-outdated-or-broken-configuration)) |
| Redis, or the version of a run is not there | 503 in `ENFORCE`. In `MONITOR` and `CONTEXT_ONLY` they pass |

Stages and flows that do not need what failed go on as usual.

**Redis**

- **Its own connection.** Guardian never uses `spring.data.redis`, so neither side can use up the connections of the other. Redis Cluster is not supported, because one script uses several keys, which a cluster can keep on different nodes.
- **Short limits:** 1 second to connect and 200 milliseconds for a command, unless the properties say something else. One script does everything before the handler and one everything after it.
- **A pause:** after 5 failures in a row, Guardian does not ask Redis for 5 seconds, and then one request tries again. During the pause nothing waits. Only saving ignores it, because its handler has already done its work. A new connection ends the pause.
- **A new connection** after 5 answers in a row that did not come, because a firewall or a failover can drop one without telling anyone. Also when Redis answers `READONLY`: after a failover, the old master is often a replica that still answers, and no run could be saved until a restart.
- **After an outage, Guardian connects itself,** every 2.5 to 5 seconds at random. Lettuce alone would double its pause up to 30 seconds, and write a warning for each attempt.
- **A host name that disappears can take longer.** With Spring Boot 3.5, Java looks it up, and remembers for 10 seconds that a name is unknown and for 30 seconds an address. Guardian does not change this, because it applies to the whole application. The security properties `networkaddress.cache.negative.ttl` and `networkaddress.cache.ttl` do. With Spring Boot 4, Lettuce asks the DNS server itself.
- **A start without Redis works.** The application waits for twice the time to connect, and then starts with a warning.
- **Every key of a run is written together with its expiry,** and a run is stored only after the handler succeeded.

**Matchers run for every request of the application,** also for those that belong to no flow. Each different matcher runs once for a request, however many versions have it. Before CEL, a simple test looks at comparisons of the method and the path with a fixed text: when one fails, the whole matcher is false. It uses plain loops and no streams, because streams made six times as much garbage as the application itself. An index of all paths would save little and make the code harder to understand.

**An expression has a limit for its work, and not for its time,** so that the same request always gets the same answer. The caller chooses the body, and could otherwise keep a CPU busy: 1,000 loops with a regular expression over 64 KiB take 2.7 seconds.

| What is counted | Work |
|---|---|
| A text that an operation or a function gets | 1 for each character, and 8 more |
| Any other value, and each value inside a list or map | 8 |
| A text for `matches()` | The same, times the number of steps in the compiled pattern |

The limit is 7 million. The most expensive expressions that we found need about 100 milliseconds on one core to reach it. An expression that exceeds it has failed, as in [decision 7](#7-expression-errors).

| What the counter does not see | Limit |
|---|---|
| A pattern such as `((x{1000}){1000}){1000}` fills the memory when it is compiled | Its size is estimated before, as in guardian-server. All patterns of an expression together can have 10,000 steps |
| A pattern that comes from the request can be far more expensive than its length | The pattern of `matches()` must be a text in the expression itself |
| Loops that read almost nothing, and conversions that fail, which cost more than their length | All loops of an expression together have at most 10,000 rounds, which take up to 150 milliseconds |
| Building the values from JSON | The body has at most 256 KiB |

**A defect in Guardian** must not break a request of the application. What happens depends on when it comes:

| When | What happens |
|---|---|
| Before the flows are asked, for example while deriving the keys | The request passes unchecked, in every mode. Nobody knows yet whether it belongs to a flow, and blocking all requests would take the application down |
| While one flow is asked, also when it cannot read the cookies or headers | `ENFORCE` answers 503, and `MONITOR` reports that it would. `CONTEXT_ONLY` is left out. Otherwise whoever finds a request that breaks a matcher could pass every check. Other flows decide as usual |
| Afterwards, until the handler runs | 503 when one of the flows of the request is enforced. Otherwise it passes, and its runs stay where they are |
| After the handler | The response is sent as it is. The run does not move on, or the browser does not hear of it |
| While counting, measuring or telling somebody about a decision | Nothing, except that the number is missing |

- **Nothing that the client chooses is read before the flows are asked.** What fails there passes unchecked, so it must not depend on the request. The first flow that the request belongs to reads the cookies and the size of the headers. When that fails, it fails for every flow of the request.
- **While a version waits,** its stages are the only other requests that read the cookies, because only a run says whether the version has started elsewhere. Guardian compares their method and path first.
- **One boundary before the handler and one after it.** Only what must go on when something next to it fails has one of its own: each flow, each lock, and the metrics.
- **Locks are released,** also when the defect came right after Redis gave the lock.
- **The application gets its whole request,** also when reading the body failed in the middle, and its own exceptions pass through unchanged. An asynchronous request that passed unchecked is not checked when it comes back.
- **`LinkageError` and `StackOverflowError` count too.** Java reports a library in a version that does not fit as `NoSuchMethodError`. After any other error, such as `OutOfMemoryError`, nobody can rely on anything, so Guardian does not catch it.
- **Work in the background goes on** after the same errors, because nothing would start it again.
- **It is visible:** an error in the log, and `guardian_requests_total` with `result="not_checked"` and `reason="unavailable"`.
- **In `ENFORCE`, `FlowContext.put` still throws,** because the run must not go on without the value.

### 29. Coming back from another site

A payment page often sends the user back with a `POST` from its own site. Browsers leave out `SameSite=Lax` cookies then, and the stage finds no run.

| Run before the stage | Way |
|---|---|
| `SERVER`, recommended for payments | The stage uses `IDENTIFIER_ONLY` or `COOKIE_OR_IDENTIFIER`, and finds the run through the payment ID in the form. The browser still has its cookie, so the next request of the user works |
| `CLIENT` | The address for the `POST` is not a stage. It answers with 303 to a `GET` of the application, and this `GET` is the stage. Browsers send `Lax` cookies with it. If the values of the form are needed, the application checks them first and passes on only an ID |

In both cases, the application has to check the signature of the payment provider. When a stage misses its cookie and the browser sends `Sec-Fetch-Site: cross-site`, the log names this reason and both ways.

**Rejected:** `SameSite=None`, also as an option for one flow. Any other site could then send requests with the cookie of the user. **Rejected:** a page from Guardian that sends the form again from the own site. It would answer in place of the application, break with a strict content security policy, and handle personal data.

### 30. Lookups

A webhook of a payment provider has no cookie. The stage before it says with `indexParams` by which values its run can be found, and the stage of the webhook says with `lookupParams` which values it looks for. Anybody can send a request with a guessed value, and a lookup must not make this useful.

**Only the application binds a value to a run.** `indexParams` reads the context and nothing else. So an application must only put values there that it created or received from the provider. If it copies a payment ID from a request without checking it, somebody can bind the payment of another user to their own run.

**Two runs with the same value: nobody gets either.** If the first run kept the value, whoever is first could lock out the real one. If the last one took it, whoever is last could take over the webhook of another user. So a value has to be new for every run, such as the ID of a payment attempt. A booking ID is not, because a replaced run stays in Redis until it expires.

**Somebody who guesses learns nothing.** All of these get 409 with `FLOW_RUN_NOT_FOUND`: no run, more than one, a run in which another stage is next, one that is too early or too late, a failed request check, a request matcher that fails only in the version of the run, and a run that another request has locked. Each asks Redis the same number of times, so the time of the answer does not show it either. Redis has an HMAC of each value, so whoever can read it cannot try out values.

**When the value is right and it is the turn of the stage, the request passes,** because Guardian cannot know who sent it. So the signature of the caller belongs before Guardian, in Spring Security or in an earlier filter. If the handler checks it, the run stays where it is, but the different answer tells that the value exists.

**A lookup never gives anybody a cookie.** A webhook would receive the run of the user, and Guardian cannot tell the browser of the user from any other. That browser needs no new cookie, because its reference always means the current state. So a version with a stage that has a lookup and stores the run with `CLIENT` cannot be used: the run would go to whoever sent the request. Keeping the run in Redis all the same would hide from the console where it really is.

**The cookie comes first.** `COOKIE_OR_IDENTIFIER` uses a lookup only when the browser sent no cookie of the flow. An expired or unreadable one is not replaced by a lookup.

**How the index works**

- The key has an HMAC of the version, the name of the group and the values with their types. The entry is a sorted set of run IDs with their expiry.
- The script that saves the run also writes its entries and removes those of the stage before, so the two never differ.
- **The entry is only a hint.** After the run is locked, Guardian calculates its values again from its context and compares them, because the run can have moved on in between.
- The search only reads. A request that finds nothing writes nothing.
- An expression returns up to 10 groups with at least one value each. An empty text is an error, because many runs could have it.
- When a lookup fails in one stage, the other stages and versions still look. All of them have to find the same run.
- When Redis is not available, the answer is 503, whatever the value is.

## Operation

### 31. Metrics

[Metrics, health and logs](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/metrics-and-logs.md) lists them. Micrometer stays optional, and Guardian counts when the application has one `MeterRegistry`. These choices are behind them:

- **Labels only have values from a limited set,** and never one of a request. The name of a flow is there for people, and its ID because two flows can have the same name.
- **`guardian_requests_total` counts what each flow says.** A request that belongs to two flows counts twice. A flow that leaves the request to another one says nothing.
- **`version` is the version whose rules decided:** the one of the run, or the one for new runs when the request has no run that it can continue. Without any version it is `unknown`, because all series of a metric need the same labels.
- **Series go away with their version.** Otherwise every publication would leave some behind until the application restarts.
- **The reason is the real one, also for a lookup.** The client never sees it.
- **The age of the configuration is infinite when there is none,** so that one alert covers both an old and a missing one.

An error of Micrometer is logged, and the request goes on. **Rejected:** observations or traces for each check. They cost more than the check itself.

### 32. Health

**Guardian never reports `DOWN` or `OUT_OF_SERVICE`.** Many platforms take an instance away then. Nothing would get better by that: all instances share the same guardian-server and Redis, so all of them would go at once, although most requests still work. `UNKNOWN` says that something needs attention, and is answered with 200. Whoever wants an alarm uses the metrics.

- The details have no address, because it could contain a password or show the inside of a network.
- The check only reads what Guardian knows already, and never waits for Redis or guardian-server.
- Guardian does not add itself to the readiness group.

**Rejected:** a status of its own, such as `DEGRADED`. Tools do not know it.

### 33. Telling the application about refused requests

An application can declare beans of `FlowRefusalListener`. Each hears about every refused request, also in `MONITOR`.

- **One thread in the background calls them,** so a request never waits, and an exception is only logged.
- **Up to 1,000 refusals wait.** More are dropped and counted, because a slow listener would otherwise fill the memory. When the application stops, those that wait are dropped.
- **It hears nothing of the request itself,** because its values are private and the request may be over.

**Rejected:** events of Spring. A listener runs in the thread that publishes the event, and an application can change this for all of its events. The thread and the limit would depend on settings that have nothing to do with Guardian.

### 34. Many requests with the same problem in the log

A flow in `MONITOR` can refuse every request, and in `ENFORCE` somebody can send blocked requests on purpose. So everything that a request can cause has the first 5 lines of a minute in full, and then one line that says how many more there were. For refused requests, the same flow, stage and reason are the same problem. A new problem is always seen at once.

- **What counts as the same problem never contains anything that a client can choose,** or a number that is different every time. Otherwise every request would be a new problem.
- After 1,000 different problems in a minute, all others count as one. This limits the harm of a mistake in the rule above.
- Only the first line of a defect has the stack trace.

**Rejected:** a sample, such as every hundredth request. A rare problem would be missing.

### 35. Tests without guardian-server

A module of its own, `guardian-spring-boot-starter-test`, gives the real filter flows from a file, keys of its own and a Redis in memory. Everything else is the code that also runs in production.

**It cannot get into production by accident.** Only the test framework of Spring reads its entry in `spring.factories`, and the starter knows nothing about it. No property, profile or bean can make an application take flows from a file or use known keys. The keys are random in every application context. **Rejected:** a property such as `guardian.mode=test`. Somebody copies it, and nothing is protected any more.

- **Without `@GuardianFlows`, all requests pass,** so tests that are not about Guardian need only the dependency. The module replaces the server, the credential, the keys and the address of Redis, also when the application configures them.
- **A flow file has the form of a published version,** so that the server can export it and a pull request shows what changed. Flows in Java code would be a second way to describe the same thing, and nobody could compare them with what is published.
- **A file with any mistake stops the test.** In production, a broken version only affects its flow, but a test that silently checks nothing is worse than one that fails. Warnings of the server are left out.
- **Flows are always enforced,** because the mode belongs to an environment and not to a version. All files of a test are of one project, because a file does not know its project.
- **`SERVER` storage runs the real Lua scripts in memory,** with the library LuaJ. A second implementation of the rules in Java would be wrong sooner or later. `flow-examples.json` runs through this module too, in memory and against a real Redis. It leaves out the examples that a flow file or a browser cannot have.
- **A test user has one cookie that never changes.** A filter before the one of Guardian exchanges it for the cookies that a browser would have by then. So a test does not carry cookies from one response to the next request.
- **Time passes for one user,** by making what is stored for their run older. A clock for the whole application would end the runs of other tests, so they could not run in parallel.
- **A run placed with `after` belongs to nobody,** and the first stage with a user takes it. A value that the stage would not keep is refused, because the real run could not have it.

### 36. Publication

Two steps that only the owner can do: push a tag, and publish the checked bundle on the page of Maven Central. The workflow can never publish on its own, because a version there cannot be taken back. [releasing.md](releasing.md) has the steps.

- **A candidate such as `v1.0.0-rc.1` never gets to Maven Central,** where it would stay forever. Its bundle is a folder that Gradle and Maven can use as a repository.
- **The signing key has a folder of its own and only one address,** because nobody can remove an address from the key servers again.
- **The tests and the build run in jobs without secrets and without a cache,** because another workflow could have put something into it.
- **No plugin of the build sees the key.** The job that has it runs no Gradle, only two short scripts. A plugin that somebody took over could still change the files before they are signed, but it cannot steal the key and sign something later.
- **Everybody can check that the workflow built a file.** The signature only says that the owner's key signed it, so a job without any other secret publishes a proof for each file, before the upload. This works because signing and uploading do not change a file.
- **The group is `io.github.prottay-ray`,** which Maven Central gives to the GitHub name. Java does not allow a hyphen in a package, so the packages begin with `io.github.prottayray`.

**Rejected:** a file with the checksums of all libraries of the build (`verification-metadata.xml`). Every update would need a change by hand, and whoever writes the checksums takes them from the same repository. Maven Central does not change a version, and the lock files fix all versions.

### 37. What stays the same in 1.x

**An application that works with 1.0 also works with every later 1.x,** without a change to its code, its properties or its dashboards. [Compatibility](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/compatibility.md#what-stays-the-same-in-1x) lists what this covers and what can change in every version.

- **Public types and members are in `api/*.api` of each module, and properties with their types and defaults in `guardian-spring-boot-starter/api/properties.txt`.** A test fails when one of them changes, so nobody does it by accident.
- **Runs in cookies and in Redis, and saved flows, stay readable** from one version of 1.x to the next. During a rollout, instances with both serve the same users.
- **New values are not a break:** a `BlockedReason`, a `RefusalReason`, a label value or a property.
- **`FlowRefusal` and `RunAssert` are interfaces,** like `FlowContext` and `FlowRun`. A record or a class with a public constructor could not get another value without breaking somebody.
- **The jars have fixed names for Java modules.** Otherwise the name would come from the name of the file.

### 38. Other stores

Another store than Redis may follow, and client-side storage may not always be a cookie.

- The rules of a flow, in the package `run`, know only `RunStore`, `RunLock` and `RunSource`. The comments of the first two say everything that a store has to guarantee, and `ArchitectureTest` fails when the rules get to know Redis or cookies.
- `RunStoreContract` tests these guarantees without knowing Redis. Another store extends this class and has to pass everything.
- **The interface stays internal.** An extension point that nobody uses is only a promise that is hard to keep.

### 39. What an instance reports

A matcher with a wrong path never fails. The flow only never starts, or stops before this stage, and nobody notices. Only the application knows its handlers. So every instance sends guardian-server [a report](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/sdk-api.md#loading-the-configuration) for the console: which versions it cannot use and why, which of its stages no handler fits, and which had requests. It contains nothing of a request or a user, and no request waits for it.

**The order counts,** because a report has room for 200 versions: first those that wait, because they start when every instance has reported them, then the published ones, and then the older ones. With the older ones, going back to one of them starts at once.

**When:** after a refresh that changed something, after the first request of a stage, and otherwise every 5 minutes. Somebody who tries a new flow is waiting for that first request to show. These rules keep the number of reports small:

- There is never more than one report for each refresh.
- The instance remembers stages by flow and matcher, as guardian-server does, and not by version. So a new version is no reason to report the same stages again, and a stage with a new matcher counts as never reported.
- After 3 reports in a row that did not arrive, the next one waits for 5 minutes. One that the server does not understand is not sent again.

**A false alarm is worse than silence.** So a stage only counts as one without a handler when all of this is true:

- No handler of Spring MVC, and no servlet or filter with a path of its own, fits its matcher. Everything in the matcher that is not a comparison of the method or the path could be true. Upper and lower case, slashes, endings such as `.json` and regular expressions in the pattern of a handler are no reason.
- The application has started, and the last refresh came to the same result, because an application can register handlers later.
- No request has done the stage since the start.

The report says nothing about handlers when something can answer requests that nobody can see from outside: functional endpoints, a `HandlerMapping` that is not one of Spring or not created yet, several `DispatcherServlet`s, another servlet or a framework such as Jersey for all paths, a filter that changes the method or the path, or no Spring MVC. Stages with `GET` are mostly not reported either, because Spring Boot answers files below `/**`. A filter for all paths that answers some of them itself still causes a false alarm, until a request has done the stage.

**Rejected:** asking Spring for the handler of an example request. It would run code of the application, and nobody knows an example that fulfils the matcher.

### 40. Flows that an application only monitors

A flow can have stages in services of several teams, and only the managers of its project can change its mode. When it blocks requests that it should not, whoever is on call for one service may reach nobody. `guardian.monitored-flows=12,15` lets this application only monitor the flows with these IDs, after a restart. [Switch Guardian off](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/switch-off.md) says how to use it.

- **It never makes anything stricter.** `ENFORCE` counts as `MONITOR`, and every other mode stays as it is.
- **It is the real `MONITOR`,** so a run that breaks a rule gets [the mark](#8-monitor-and-context-only-modes). Other services of the flow go on enforcing it, and block such a run.
- **The ID and not the name,** because a name can change, and two flows can have the same one.
- **Nobody should forget it.** There is a warning at every start, `monitoredFlows` in the health, and a part in the report for the console. The health stays `UP`, because somebody wants it like this.
- **An ID that does not exist is a warning,** because a typing mistake at night must not keep the application down.

**Rejected:** a change without a restart, for example through an actuator endpoint. It would be a second way to switch off protection that has to be secured, and each instance would have to be told. **Rejected:** a list of flows to switch off completely. `MONITOR` blocks nothing either, and keeps the context that the application needs.

### 41. Switching Guardian off

`guardian.enabled=false` stops everything that Guardian does in an application, after a restart. Only an empty `FlowContext` stays, so that code which uses it still starts.

- **The value is read like every Boolean in Spring,** so `off` works too. The usual condition of Spring Boot would leave Guardian on with everything except `false`, without a word.
- **Any other value stops the start,** also an empty one. Nobody can guess what `flase` should do: Guardian would go on although somebody wanted it off, or nobody would check anything because of a typing mistake.
- **No other property is read,** because a wrong one can be the reason for switching it off.
- **There is a warning at every start,** because an application without Guardian has no metrics, no health and no report that could show it.
- **In a native image, a warning says that Guardian is still on** when the property is `false` only at the start. Spring chooses the beans when the image is built. The start does not fail, because an application that is down is worse than one with Guardian.

It needs a restart for the reasons in [decision 40](#40-flows-that-an-application-only-monitors).
