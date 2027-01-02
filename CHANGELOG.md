# Changelog

This file lists what changes for the people who use the SDK. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the version numbers follow [Semantic Versioning](https://semver.org). Server, console and SDK share one version number.

## [Unreleased]

The first release will be 1.0.0.

### Added

- A starter for Spring Boot 3.5 and 4 that loads the published flows at startup and keeps them up to date in the background
- Messages at startup that name every wrong or missing property and say what to change
- Requests are checked against the published flows. A request that comes in the wrong order, too early, too late or too often, or that fails a check, is blocked in the mode `ENFORCE` and reported in `MONITOR`. In `CONTEXT_ONLY`, Guardian checks nothing and only passes values on
- `FlowContext` passes values such as a booking ID from one request to the next. With client-side storage, they travel in an encrypted cookie, and your services store nothing
- With server-side storage, a Redis of your services keeps the run after a stage, encrypted. Then the stage counts exactly once in a run. No request to another stage uses Redis
- A run ends at the latest 30 days after it started
- `guardian.cookie.domain` lets services under different host names share a flow
- `BlockedRequestHandler` replaces the response to a blocked request
- A defect in Guardian, or a library that does not fit, does not break the requests of your application, and does not end the refreshes of the flows. Only requests of an enforced flow can get 503. What passed unchecked because of a defect is in the log and in `guardian_requests_total`, and [there is an alert for it](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/metrics-and-logs.md#requests-that-passed-unchecked)
- An application starts with the last flows when guardian-server is down, refuses its credential, or gives an answer that cannot be used. It waits about 10 seconds at most, and an error in the log says what to do. The flows are saved in the Redis of Guardian and in the file in `guardian.configuration.file`
- Metrics through Micrometer, when the application has it: what flows say about requests and why, the time that Guardian adds, Redis, and the age of the configuration
- A part `guardian` in the health of the application. It never says `DOWN`, so Guardian cannot take an application out of service
- `FlowRefusalListener` tells the application about refused requests
- When Redis cannot be used from the start, the log says why, and says it again when a later attempt fails for another reason, such as a wrong password after a network that was not ready
- The log names the part of a request check that failed, without values of the request. It says so in words when a text was compared or joined with a number
- The log has a summary when many requests are refused for the same reason, or cause the same warning or error
- Lookups: a request without a cookie, such as a webhook of a payment provider, finds its run by a value that the application stored. It never receives the cookie of the user
- `guardian.run.owner=authenticated-user` or a `RunOwnerProvider` lets a run belong to its user, so that a stolen cookie is worthless for anybody else
- `guardian-spring-boot-starter-test` tests an application without guardian-server, keys and Redis. A test can begin in the middle of a flow, let time pass, and ask where the run is and what its context has. [The flow file](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/flow-file.md) says how a flow is written down
- Every module has a list of its libraries (SBOM, CycloneDX), and a fixed name for Java modules
- [What stays the same in 1.x](docs/decisions.md#37-what-stays-the-same-in-1x), and [what holds against an attacker](https://github.com/Prottay-Ray/guardian/blob/main/docs/concepts/security.md)
- [Applications of every kind](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/applications.md) says how Guardian works with Spring Security, proxies, CORS, a servlet path, virtual threads, native images and more
- An application with WebFlux does not start with Guardian, and says why. Without this, nobody would check its flows
- The last stage of a flow can use server-side storage, so that a flow with a cookie ends exactly once, for example with one payment. Only a marker is stored
- Every instance tells guardian-server which versions it cannot use, which stages had requests, and which stages fit no handler of the application. The console shows it, the first request of a stage within about 30 seconds, also after a new version changed its matcher, and the log has a warning for a stage without a handler
- `request.segments` has the parts of the path, so that a check can compare the ID in it: `request.segments[1] == string(context.tripId)`
- Several flows can share a request, such as one payment page for hotels and tours. A version says `sharesRequests`, and then an enforced flow of the same project can allow the request with a run from before
- `guardian.monitored-flows` lets one application only monitor some flows, for example when a flow of another team blocks it at night. The console shows it
- `guardian.enabled=false` switches Guardian off completely after a restart, also when its other properties are wrong. A warning at every start says so. `off`, `no` and `0` work too, and a value that is neither true nor false stops the start. [Switch Guardian off](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/switch-off.md#switch-guardian-off) says what stops, and what it means for other services. A native image fixes the property when it is built, and warns at the start when somebody sets it to `false` later
- `guardian_requests_total` and `guardian_stages_total` have the label `version`, so you see [how much traffic each version of a flow gets](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/metrics-and-logs.md#traffic-of-each-version). The series of a version go away with it
- The metric `guardian_keys` shows the ID and the fingerprint of every key that an instance accepts, and which one it uses. The new guide for replacing a key says how to see that a step is complete

### Changed

- When an application cannot start because guardian-server gives it no flows and none are saved, the error says why there is no copy, for example that the file in `guardian.configuration.file` does not exist yet. It names what helps first, and `guardian.configuration.required=false` last
- **A step that was sent again after it was done gets the new code `FLOW_RUN_OUTDATED`** instead of `FLOW_RUN_NOT_FOUND`, when the run was in the cookie before a stage with server-side storage. The texts of both codes ask to check whether the step is done, before the user starts again. The metrics have `reason="outdated"` for it, and a `FlowRefusalListener` gets `OUTDATED`. The documents say [what to do when the last step comes twice](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/blocked-requests.md#when-the-last-step-comes-twice)
- The log, the health and exceptions name a flow as `Flow "Order" (ID 1)` instead of `Flow "Order" (1)`, so that nobody takes the ID for the version. The IDs of environments and versions are written in the same way
- The log line of a refused request names the version of its run, such as `for stage "Pay" of version 7`. When this application cannot use that version, the line says so with its number
- **With a file and a Redis, the last flows are saved in both,** and the newest copy counts. So an application with an empty disk also starts while guardian-server is down. The copy in Redis is found after the credential was replaced too. The log names the environment of the saved flows, and flows of several environments are never mixed up. The user of Guardian in Redis needs the new right `+hgetall`
- A flow whose setting cannot be read, for example because it has a new mode, no longer keeps all flows from getting their changes. It goes on with its last setting, and `guardian_unreadable_settings` shows it
- **An enforced flow whose versions cannot be used answers 503.** Before, all of its requests passed unchecked. An older version that can be used goes on first, also after a restart. `guardian_unusable_versions` has the new labels `mode` and `effect`, which say what happens to requests
- **A new version starts when every connected instance has it and can use it,** and no longer 60 seconds after its publication. Until then, the version before it goes on, and nothing changes for requests. The first version of a flow checks nothing before it starts. `guardian_unusable_versions` has the new `effect="waiting"` for a version that this application cannot use, which refuses no request, so leave it out of alerts. [Decision 5](docs/decisions.md#5-new-versions-across-services) has the details. This needs a guardian-server that knows it too
- **All instances use a new version within about 5 seconds after its start,** and guardian-server knows it about a second later. Before, both took up to 30 seconds. While a version waits, an instance asks every 3 to 5 seconds, for 5 minutes at most. A new mode and a flow that is switched on or off are confirmed within a second too, after the instance received them
- Every instance reports all versions that runs can still have, so that going back to an older version starts at once
- The group is `io.github.prottay-ray` instead of `io.github.prottayray`, because Maven Central gives this name to the owner. Change it in your dependencies. The names of the Java packages stay the same
- The module for tests is `guardian-spring-boot-starter-test` instead of `guardian-spring-boot-test`, as Spring Boot recommends. Change it in your dependencies. The names of the Java packages stay the same
- **The SDK needs guardian-server 1.0.0.** Versions of flows have random IDs. Cookies, runs in Redis and saved flows of earlier builds are not read, so users who are in the middle of a flow start again
- **A flow without a run for a request blocks it, also when another flow allows it.** Before, any enforced flow with a run let the request pass. Turn on `sharesRequests` in flows that have the same request
- A service gets only the expressions that it evaluates itself. The answers of guardian-server are packed
- The log names a stage without a number, and a version with its number and its ID
- **The earliest and the latest time of a stage are exact when its run is in Redis.** Before, 5 seconds were always tolerated, so an earliest time of up to 5 seconds had no effect. The tolerance stays for a run in the cookie, because the clocks of instances can differ, and for the expiry of every run
- **A key that is readable text is refused at the start** as not random, for example Base64 of `0123456789abcdef0123456789abcdef`. Create keys with `openssl rand -base64 32`
- **After an outage of Redis, stages with server-side storage work again within about 5 seconds.** Before, it could take more than 30 seconds. The log no longer has a warning with a stack trace for each attempt to connect
- Instances that start together do not ask guardian-server again at the same moment, because the pauses between their attempts have a random part. When it is only too busy at first, the log has no warning

### Fixed

- When a handler called `response.reset()` after it had written text, the text that it wrote afterwards was lost, and the client got an empty response. Now it arrives, as without Guardian
- When a proxy answered that nothing changed, although the application did not ask for changes, an application without flows failed with a `NullPointerException`, and one that missed some versions did not ask for them again. Now this is an answer that cannot be used, and the log says so
- After an older database of guardian-server was restored, a run could have a version that does not exist any more, and its user got `FLOW_UNAVAILABLE` until the run expired. Now the user can start again

- A run that broke a rule in `MONITOR`, or moved on in `CONTEXT_ONLY`, could go on after a change to `ENFORCE`. Now it is blocked with the reason `before_enforce`, and the user has to start the flow again. Runs that kept the rules in `MONITOR` go on
- A request that finds its run with a lookup is blocked when the request matcher of another stage fails, for example because the body cannot be read. This was already so with a cookie, and when a run starts
- Guardian made up to 170 KB of garbage for each request in an application with many flows, also for requests of no flow. Now it is about 4 KB for those
- After a failover of Redis without Sentinel, Guardian stayed connected to the old master when that became a replica. No stage with server-side storage worked until a restart. Now Guardian connects again
- An application that stops and starts again within the same process, for example a test context that Spring Framework 7 pauses, failed to start with a `RejectedExecutionException`. Now its flows are refreshed again, and it keeps the last ones while guardian-server is down
- After a restart by `spring-boot-devtools`, threads of the connection to guardian-server stayed. This could still happen when the application stopped in the middle of a refresh
