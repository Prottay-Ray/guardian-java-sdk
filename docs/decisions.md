# Decisions for the Java SDK

These are the choices that the specification leaves open, and those that the server and the console have changed since. The code follows them. A change to a decision is made here first.

| Status | Meaning |
|---|---|
| Accepted | Agreed as first recommended |
| Changed | Agreed, but differently from the first recommendation, or more precisely |
| Agreed | Written down with its reasons, and agreed in a review |

## Overview

| # | Question | Answer | Status |
|---|---|---|---|
| [1](#1-supported-platforms) | Which Java and Spring Boot versions? | Java 17, Spring Boot 3 and 4. Java 11 with Spring Boot 2.7 can follow | Changed |
| [2](#2-libraries-in-the-core) | Which libraries may the core bring along? | Jackson 2 streaming, SLF4J and Nimbus JOSE JWT. CEL is inside the jar, under our own package names | Changed |
| [3](#3-startup-without-a-configuration) | What if no configuration can be loaded at startup? | Start from the newest one that is saved in a file or in Redis, whatever the reason is. Without one, do not start | Changed |
| [4](#4-outdated-or-broken-configuration) | What if a later refresh fails, or a version is broken? | Keep the last valid one. A broken version affects only its flow | Changed |
| [5](#5-new-versions-across-services) | When may new runs use a newly published version? | When every connected instance has loaded it and can use it | Changed |
| [6](#6-values-in-expressions) | What exactly do expressions see? | What Spring gives to the handler | Changed |
| [7](#7-expression-errors) | What if an expression fails? | Never counts as a match or a pass | Accepted |
| [8](#8-monitor-and-context-only-modes) | How do runs move when nothing is enforced? | They follow what really happened, and nothing is ever blocked. `ENFORCE` does not accept runs that broke a rule before | Changed |
| [9](#9-when-a-stage-counts-as-done) | When does a stage count as done? | Response check, or a status below 400 | Accepted |
| [10](#10-one-request-several-flows) | One request matches several flows. Which must allow it? | Every flow of which it is a stage. A flow without a run gives way only when its version shares its requests, and an enforced flow of the same project allows the request with a run from before | Changed |
| [11](#11-flows-that-are-switched-off) | What happens to running requests when a flow is switched off? | Guardian ignores the flow at once | Accepted |
| [12](#12-responses-to-blocked-requests) | What does a blocked client receive? | 409 or 503 with a stable code | Accepted |
| [13](#13-context-in-application-code) | How does application code use the context? | `FlowContext` with `put` and `get` | Accepted |
| [14](#14-requests-at-the-same-time) | Two requests for one run at the same time? | Reject the second one, when the run is in Redis before or after the stage | Changed |
| [15](#15-failure-after-the-handler-ran) | The handler ran, but Guardian cannot save the run? | Return the response, report an error | Accepted |
| [16](#16-body-size-and-streaming) | How much of a body is kept in memory? | 256 KiB, only when needed | Changed |
| [17](#17-place-in-the-filter-chain) | Before or after Spring Security? | After | Accepted |
| [18](#18-starting-a-flow-again) | A browser starts the same flow twice? | One cookie for each flow. The new run replaces the old one | Changed |
| [19](#19-lost-responses) | The browser never received the new cookie? | With `CLIENT` the old cookie still works. With `SERVER` the reference stays valid | Agreed |
| [20](#20-context-too-large) | The context does not fit in the cookie? | `put` fails at once. Context never moves to Redis on its own | Changed |
| [21](#21-shared-keys) | Where do the cookie and index keys come from? | One configured key for each key ID. All others are derived from it | Changed |
| [22](#22-types-in-lookups) | Is `12345` the same as `"12345"` in a lookup? | No | Accepted |
| [23](#23-who-a-run-belongs-to) | Is a run tied to a signed-in user? | Optional. One property with Spring Security, or a bean. For everybody else, there is no run | Changed |
| [24](#24-stage-ttl) | Is the stage TTL required? | Yes, except on the last stages. A run is in a cookie for 24 hours at most | Changed |
| [25](#25-environments-and-audiences) | How are environments and audiences kept apart? | Separate keys and Redis data | Accepted |
| [26](#26-encryption-of-the-cookie) | How is the cookie encrypted? | JWE with `dir` and `A256CBC-HS512` | Agreed |
| [27](#27-old-cookies) | What if somebody sends an old cookie again? | A visit number lets a run enter Redis only once from each cookie phase | Agreed |
| [28](#28-failures-and-load) | What if Redis is slow, or an expression expensive? | Short limits, a pause after failures, and a limit for the work of an expression | Changed |
| [29](#29-coming-back-from-another-site) | A payment page sends the user back with a `POST`? | Find the run with a lookup, or redirect to a `GET` | Changed |
| [30](#30-lookups) | A request has no cookie. How does it find its run, and what can somebody do who guesses? | By values that the application put into the context. A guess looks like no run, and never gets a cookie | Agreed |
| [31](#31-metrics) | What do operators see, and under which names? | Metrics through Micrometer, with names of flows and stages but never values of a request | Agreed |
| [32](#32-health) | Can Guardian make an application unhealthy? | Never. `UNKNOWN` says that something needs attention | Agreed |
| [33](#33-telling-the-application-about-refused-requests) | How does an application react to a refused request? | Beans of `FlowRefusalListener`, in a thread of their own | Agreed |
| [34](#34-many-requests-with-the-same-problem-in-the-log) | What if many requests are refused, or cause the same error? | 5 lines a minute for each problem, then their number | Changed |
| [35](#35-tests-without-guardian-server) | How do people test their application with Guardian? | A module for tests, with flows from a file. Everything else is the real thing | Agreed |
| [36](#36-publication) | How does a version get to Maven Central? | A tag uploads it, and the owner publishes it by hand | Agreed |
| [37](#37-what-stays-the-same-in-1x) | What can an application rely on? | Public classes, properties, codes, metrics and the flow file stay the same in 1.x | Agreed |
| [38](#38-other-stores) | Can runs be somewhere else than in Redis? | Not yet. The rules do not know Redis, so another store needs no change to them | Agreed |
| [39](#39-what-an-instance-reports) | How do people notice that a flow cannot work in an application? | Every instance reports versions that it cannot use, stages without a handler, and stages with requests | Changed |
| [40](#40-flows-that-an-application-only-monitors) | A flow of another team blocks a service at night. What can its owner do? | Set `guardian.monitored-flows` to the ID of the flow. This application then only monitors it | Agreed |
| [41](#41-switching-guardian-off) | How does somebody get rid of Guardian in an emergency? | `guardian.enabled=false` and a restart stop everything in this application | Agreed |

## Configuration

### 1. Supported platforms

**Agreed:** Java 17 or later, and both Spring Boot 3 and 4, for Servlet applications.

Java 11 can follow after 1.0, when a real team asks for it. [The plan](#java-11-and-spring-boot-27) keeps the way open.

**How:** one starter supports Spring Boot 3.5, the last 3.x version, and 4.x. It is compiled against 3.5, and every build compiles and runs its tests with both.

Spring Boot 3.5 gets no more free updates: 3.5.16 is the last release, and some of its vulnerabilities are only fixed in Spring Boot 4 or with commercial support. The SDK keeps supporting it, because many companies still use it and the starter does not bring it along. We recommend Spring Boot 4.

**WebFlux:** a reactive application does not start with Guardian, and the message says why. If Guardian only stayed out of the way, the application would answer every request as if all were well, although nobody checks its flows. With `guardian.enabled=false` it starts. Applications without a web server get a `FlowContext` that is always empty, and nothing else.

These parts differ between 3.5.16 and 4.2.1:

| Part | Spring Boot 3.5 | Spring Boot 4.2 |
|---|---|---|
| Redis auto-configuration | `RedisAutoConfiguration` | `DataRedisAutoConfiguration`, in another package and module |
| `HealthIndicator` | In `spring-boot-actuator` | In `spring-boot-health`, in another package |
| Jackson | 2 | 3, with 2 still available |
| Spring Framework | 6.2 | 7.1 |

#### Java 11 and Spring Boot 2.7

Java 11 means Spring Boot 2.7 in practice, because Spring Boot 3 needs Java 17. Spring Boot 2.7 uses `javax.servlet` instead of `jakarta.servlet`, so it needs its own starter.

**Agreed:** nothing of this exists yet, but the names are fixed, because Maven Central never forgets one.

| Module | Java | For |
|---|---|---|
| `guardian-core` | 11 | Everybody |
| `guardian-spring-boot-starter`, `guardian-spring-boot-starter-test` | 17 | Spring Boot with `jakarta.servlet`, as today |
| `guardian-spring-boot-starter-javax`, `guardian-spring-boot-starter-test-javax` | 11 | Spring Boot 2.7 |

- **There is only one core.** A flow can cross an old and a new service. Both have to read the same cookies and decide in the same way, so the core is never copied.
- **No name contains a version.** One starter serves Spring Boot 3.5 and 4, and with `boot3` in its name, people on Spring Boot 4 would think that it is not for them. The suffix names the real difference. There is a new name only when one jar cannot serve both.
- **The module for tests ends with `-starter-test`,** as [the documentation of Spring Boot](https://docs.spring.io/spring-boot/reference/features/developing-auto-configuration.html#features.developing-auto-configuration.custom-starter.naming) asks for, because it brings the starter along and configures tests by itself. The suffix for `javax` comes after it.
- **All modules have the same version number,** and no version or classifier says something about Java.
- **Packages and classes have the same names in both starters.** A team that upgrades Spring Boot changes the dependency, and `javax` to `jakarta` in its code.
- **The public API needs nothing newer than Java 11.** The build compiles it for Java 11 and fails otherwise, because a record or a newer type could not be taken back in 1.x.
- **A newer Java needs no new module,** only one more run of the tests.

**Both starters come from the same source.** The build replaces `jakarta.servlet` with `javax.servlet` and compiles the result for Java 11 and Spring Boot 2.7. Only classes that are really different exist twice. This was tried with a copy of the code, without rewriting it for Java 11. After this replacement, 5 of the 113 files of both modules still needed a small change, and another 5 use SSL bundles. Then 770 of 790 tests passed with Spring Boot 2.7 on Java 17, and 6 were skipped. Of the 14 that failed, 9 only expect something else, such as the name of a bean. The other 5 are in the table below.

**Rejected:**

- A shared module for what needs no Servlet API. The filter and its wrappers are the most delicate part, and would still exist twice. It would also be one more module on Maven Central, compiled against one version of Spring and used with three.
- Changing the finished jar. It would still need Java 17, and no compiler would see what Spring Boot 2.7 does not have.

What has to change then:

| Part | Why |
|---|---|
| The code of the core and both starters | Java 11 has no records, no patterns for `instanceof`, no `switch` with a result and no text blocks. Records are most of the work: there are almost 100 |
| `Stream.toList`, `HexFormat`, `RandomGenerator`, `InstantSource`, `CompletableFuture.exceptionallyCompose`, `@Serial` | Newer than Java 11 |
| Logging with `Logger.atLevel` and `atError` | Spring Boot 2.7 brings SLF4J 1.7, which does not have them |
| Reading JSON | Spring Boot 2.7 brings Jackson 2.13, which does not limit how deep JSON can be nested. Jackson does so since 2.15, so the SDK then needs its own limit |
| `guardian.redis.ssl.bundle` | SSL bundles exist since Spring Boot 3.1 |
| The check that Spring Security runs before Guardian | It uses methods that the older `AbstractFilterRegistrationBean` does not have |
| Metrics, the listener for Redis connections, reading flow files | Newer methods of Micrometer, Lettuce and Spring. Older ones do the same in all versions |
| `GuardianProperties` | Without records, each version of Spring Boot needs another annotation for the constructor |
| The search for handlers with lazy beans | With Spring Boot 2.7, it found nothing to report. Why is not known yet |
| The tests | JUnit 6 needs Java 17 |

CEL with its libraries, Jackson, Nimbus, Lettuce, SLF4J and Micrometer have class files for Java 8.

**Java 8 stays rejected.** It would also need another HTTP client, because that of the JDK is newer.

### 2. Libraries in the core

An SDK shares the classpath of the application. Every library that it brings along can clash with the version that the application needs.

**Agreed:** `guardian-core` depends only on

- `jackson-core` 2, the streaming parser, to read JSON
- SLF4J
- Nimbus JOSE JWT for the [encrypted cookie](#26-encryption-of-the-cookie), instead of our own cryptography. The version is 9.37.4, the oldest one without a known vulnerability and the one of Spring Security 6.5. An application can use a newer one

It uses the JDK for HTTP and HMAC. Redis access is an interface in the core. The starter implements it with [Lettuce](https://github.com/redis/lettuce), as an optional dependency: an application whose flows only use client-side storage needs neither Redis nor its libraries.

**Lettuce, and not Spring Data Redis** as planned at first. Spring Data Redis uses Lettuce too, but its starter gives the application a Redis connection of its own to `localhost`. An application that needs no Redis itself would then report that it is down. Lettuce alone configures nothing, Spring Boot knows its version, and the same code works with Spring Boot 3.5 and 4.

**JSpecify is not a dependency,** although the public API uses its `@Nullable` and `@NullMarked`. An application does not need these annotations to compile or to run. This was tried with Spring Boot 3.5 and without JSpecify: Java 17 and 25 give no warning with `-Xlint:all -Werror`, and Kotlin 2.2 still refuses code that forgets that `FlowRefusal.stageName()` can be null. Spring Boot 4 brings JSpecify along.

**Only `guardian-spring-boot-starter-test` uses LuaJ,** to run the scripts for Redis in memory. Applications have that module only in their tests, see [decision 35](#35-tests-without-guardian-server).

**CEL is part of the jar, under Guardian's own package names.** The build moves `dev.cel:cel` 0.16.0 and everything it needs to `io.github.prottayray.guardian.core.internal.shaded`. This was tested by running the same expressions with other versions on the classpath:

| Library | CEL 0.16.0 brings | Works from | Fails with |
|---|---|---|---|
| Protobuf | 4.36.2 | 4.36 | 3.19, 3.21, 3.25, 4.28, 4.29, 4.31, 4.33, 4.35 |
| Guava | 33.7.2 | 31.1 | 20, 23, 25.1, 28.2, 30.1.1 |
| ANTLR | 4.13.2 | 4.10 | 4.7.2, 4.9.3 |

Generated Protobuf code does not run on an older library. So CEL would break every application that uses gRPC with any release before 4.36, or force a new version of Protobuf on it.

- **Cost:** the jar has 7.9 MB, and all but 0.3 MB of it is CEL with its libraries: Guava 2.7 MB, Protobuf 1.6 MB, CEL itself 1.6 MB, ANTLR 0.3 MB and RE2J 0.1 MB.
- **Nothing is cut out of these libraries.** Classes that no code of Guardian refers to, directly or through others, make up 1.7 MB. Only 0.7 MB of that are whole packages, such as `graph`, `cache`, `io` and `hash` of Guava, and the rest is spread over packages that are needed. Protobuf and Guava also load some classes by name, which such a search does not see. A smaller jar would hardly make a start faster, because Java never loads a class that nobody uses, and a missing class would only show in a running application. Whoever wants to remove the whole packages has to try a native image too, which our build does not do.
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

1. Load it from guardian-server. Problems that can pass, such as a timeout, are tried again until `guardian.configuration.startup-timeout` (30 seconds) is over, or for 10 seconds when there is a saved configuration. A refused credential is not tried again.
2. If the server gives none, use the saved configuration, **whatever the reason is**. An error in the log says how old it is, what is wrong and what to do. So applications can restart and scale up.
3. Otherwise the application does not start, and the message says what to change.

**The pauses between the attempts have a random part.** Usually they are 0.5, 1, 2, 4 and then always 5 seconds, and each one is between half and one and a half times as long. Otherwise thousands of instances that start at the same moment would all come back at the same moment, and guardian-server would be too busy again. On average, an application starts as fast as without the random part, and the first pause is at most 0.25 seconds longer. No pause ends after the limit of point 1. When less time is left, the pause is shorter, and when not even half of it fits, the start stops trying.

**`Retry-After` does not count.** When guardian-server has more requests than it can answer, it says 429 with `Retry-After: 2`:

- It says the same to everybody, so it does not spread the instances. Only the random part does.
- These requests have already waited 2 seconds there, and the pauses get longer by themselves.
- With saved flows, a start has only 10 seconds. Longer pauses mean fewer attempts, so more instances would start with old flows.
- A proxy can send any value, also one that is longer than the start may take.

**The log stays calm while the start can still succeed.** Each attempt that fails is an `INFO` with the reason and the pause. Only the end of a start that got no flows is an error or a warning. The first refresh and the first report about the instance follow within seconds, when guardian-server can still be busy. When it answers one of them with 429 or 5xx, a warning only comes if the next one fails too.

**Where it is saved:**

| Configured | Saved in |
|---|---|
| `guardian.configuration.file` | This file. It is replaced as a whole, so a crash never leaves half of it |
| The runtime Redis | Redis, once for all instances of a service with the same audience and environment. The first instance with a new configuration writes it |
| Both | Both. When one of them cannot be written, a warning says so, and the other one is still written |
| Neither | Nowhere. One line in the log at startup says so |

A container only keeps the file on a volume that survives a restart.

**Which copy is used.** Guardian reads the file and then Redis, and takes the newest copy that it can use. When that one is damaged, or was written with a key that this application does not have, it takes the other one. So an empty disk is no problem when Redis has a copy, and neither is a Redis that is down when there is a file.

**Changed: a new credential finds the copy too.** Before, the name of the copy in Redis contained the ID of the credential. Whoever replaced a credential while guardian-server was down, or made a mistake with the new one, had no copy any more. Now the name has the service and the audience.

**The flows of another environment never come unnoticed.** Production and staging can share a Redis, and by mistake even a key. Only a credential says for certain which environment an application belongs to, because it exists in only one. So each copy has the ID of the credential that got it, and Redis also knows the environment of each credential that has saved there:

| The credential of this application | What is used |
|---|---|
| Is known | Only copies of its environment |
| Is new, and all copies that its keys can read are from one environment | This environment. The error in the log names it, and asks to check it |
| Is new, and there are copies of several environments that its keys can read | None, because each choice could be wrong. The log names the environments. The application only starts when guardian-server answers |

- **With different keys in each environment**, as [decision 21](#21-shared-keys) asks for, the last case cannot happen, because the copy of another environment cannot be read.
- **The log always names the environment** of the saved flows that an application starts with.
- When guardian-server answers later and names another environment, a second error says so. The right flows are used from then on. Runs of the time before belong to the other environment and are not found any more, so these users start again.

Only a complete configuration is saved, with all versions that runs can still have. When saving fails, every refresh tries it again.

The saved copy is not secret, but nobody may change what is enforced. It has an HMAC with a [derived key](#21-shared-keys) that covers the service, the environment and the audience. The HMAC does not stop someone who can write to the file or to Redis from putting back an older copy. Therefore the age is reported, and the copy is only used at startup.

A copy also names its format. The number changes whenever the SDK reads a delivered field differently, and a copy with another number is not used. Otherwise, a renamed field would be missing in an older copy without a word. For the list of values that a stage keeps, that would mean to keep every value. For the same reason, a delivered version without `contextKeys` cannot be used, while `null` keeps every value.

**Changed: a refused credential also leads to the saved copy.** Before, it stopped the start, so that revoking a credential has an effect. But running instances keep their flows anyway, so this had no effect until the next deployment, and then nothing started. The usual reasons are mistakes: a rotated secret after its grace period, a wrong clock, a service that somebody deactivated, or networks that do not include the application any more. Guardian must never be the reason why an application is down. The same holds for an answer that cannot be read, a wrong address, and a defect in Guardian.

- **It is loud.** The log has one error with the reason and what to do. The health is `UNKNOWN` with `refreshFailed`, and the metrics count the failures and show the age, as for a running instance whose refresh fails.
- **What this costs:** an application whose credential was revoked keeps checking requests with old flows, and no change in the console reaches it. To switch off Guardian there, use `guardian.enabled=false`.
- Without a saved copy, the application still does not start, unless `guardian.configuration.required=false` allows it. The error names the ways out in the order in which they help: reach guardian-server, give the application a copy for the next time, and only then this property, because with it all requests pass unchecked.

**Why 10 seconds:** a new instance should wait for a short restart of guardian-server, because the saved flows can be old. Waiting longer only delays a deployment. The limit counts from the first attempt, and an attempt that has begun goes on. With the default `request-timeout` of 5 seconds, a server that accepts connections and never answers delays the start for 11 seconds. It can take longer when `request-timeout` is longer, or when guardian-server answers slowly but does answer. Breaking this off would throw away flows that are about to arrive.

`guardian.configuration.required=false` is for development. The application then starts without a configuration, with a warning. Requests pass unchecked until the first load succeeds.

### 4. Outdated or broken configuration

**Agreed:**

- Ask for changes every 30 seconds, minus a random part of up to a fifth, using `If-None-Match`. The first time is at a random moment in the first 10 seconds. Each instance keeps its own pause of 24 to 30 seconds, counted from the end of the last refresh, so instances that started together do not stay together. The same holds after an outage of guardian-server: every instance goes on in its own rhythm. When many hanging requests get their answer at the same moment, the next ones are spread over 6 seconds.
- Two things make an instance ask earlier: a [version that waits](#5-new-versions-across-services), and a change that guardian-server should know this instance has. After a change, the instance asks once more within a second, with the new `If-None-Match`. So the console shows within seconds who has a new mode, a flow that was switched on or off, or an older version that somebody went back to. The start of an application alone is no reason, because many instances can start together.
- The answers are packed with gzip, because expressions and IDs repeat a lot. The unpacked answer may have 64 MB at most, so a wrong or evil answer cannot fill the memory of the application. 100 versions have about 0.3 MB.
- Load the settings of all flows first, and then only the versions that this instance does not have. A version never changes. See [below](#which-versions-are-loaded-when).
- When a refresh fails, keep the last valid configuration without a time limit. Report its age in health and metrics.
- An answer is used as a whole or not at all. An unknown `contractVersion`, a missing field or a flow whose ID cannot be read rejects all of it, and so does a load that stops before the versions for new runs are there.
- **A version that cannot be used affects only its flow.** This is the case when an expression does not compile, or when a stage is incomplete. The settings of all flows still apply, so another flow can be switched off in an emergency.

- **A setting that cannot be read affects only its flow.** See [below](#a-setting-that-cannot-be-read).

**What new runs of the affected flow use,** the first of these that this instance can use:

1. The version before it, as delivered by the server ([decision 5](#5-new-versions-across-services)).
2. The version that new runs of this instance used last.
3. The newest version with a smaller number that a run in progress can still have. So a restart changes nothing: the start loads the older versions at once when a flow would otherwise have none, and saved flows contain them anyway.

A broken version is reported once, with an error in the log that names the flow, the version, the stage, the problem, and what it means for requests.

**Changed: what `ENFORCE` cannot check does not pass.** Before, every request of a flow without any usable version passed, also in `ENFORCE`, because nobody knew which requests are its stages. But mostly this is known. guardian-server promises that `stageKey`, `name`, `serviceName` and `requestMatcher` keep their meaning in all of 1.x, whatever else a version needs. So Guardian reads them also from a version that it cannot use:

| What can be read | New runs | Requests for a stage of this service, in `ENFORCE` | `effect` in the metric |
|---|---|---|---|
| An older version can be used | Use the older one | Are checked with its rules | `older_version` |
| Only which requests are its stages | Do not start | 503 `FLOW_UNAVAILABLE` | `unavailable` |
| Not even that, for at least one stage | Do not start | Pass for this stage, because blocking all requests of the application would be worse. For all other stages 503 | `unprotected` |
| New runs do not need the version | Use the right one | Only a run that already has it gets 503 | `runs_in_progress` |
| The version waits for its start | Use the right one | Nothing changes | `waiting` |

- In `MONITOR` these requests pass and are reported, as everything else. In `CONTEXT_ONLY` and for a flow that is switched off, nothing happens.
- Such a flow never leaves a request to another one, because nobody knows whether the version shares its requests.
- When a stage is new in the version that cannot be used, and an older version goes on, its requests pass, because the older version does not know this stage. Only a run that another service started with the new version gets 503.
- These answers do not make Guardian ask guardian-server at once, because only a newer SDK or another version helps.

**Changed: every service compiles only what it needs.** Before, it compiled the expressions of all services, so that services with the same SDK agree on which versions they can use. guardian-server now delivers an expression only to the service that evaluates it, so that a service does not learn how another one checks its requests. The exception is `indexParams`: every service gets those of all stages, because the next stage has to remove the entries of the stage before it.

So one service may be able to use a version that another one cannot. This is rare: guardian-server compiles every expression with the same CEL when somebody finalizes a version. It takes a service with an older SDK, for example when a version needs a rule that this SDK does not know. Such a version does not start by itself ([decision 5](#5-new-versions-across-services)). When somebody starts it anyway, or when the older SDK is deployed later:

- **The service with the first stage decides which version a new run gets.** When it can use the version, runs start on it.
- **The service that cannot use it answers 503 `FLOW_UNAVAILABLE` to these runs in `ENFORCE`,** and passes them in `MONITOR`. It never guesses, and it never takes the rules of another version.
- **The console shows it,** because every instance reports which versions it cannot use, and why. The log of the application has the same.
- **The way out** is to update the SDK of that service. Until then, publish the version before it again. New runs use it at once, because every instance still has it.

**Changed: the server waits until every connected instance has said that it can use a version.** This was rejected before, because an instance that hangs would stop every publication. But it only counts as connected for 90 seconds after its last request, the console shows for whom a version waits, and somebody can start it anyway.

**Rejected:** the services agree on a version among themselves.

**A version can need rules that this SDK does not know.** It names them in `requires`, which is empty in 1.0. A name that the SDK does not know makes the version unusable, whatever else it contains. Without this, an older SDK would ignore a field that it does not know, and enforce something else than the console shows.

A run that already uses the broken version cannot be checked. In `ENFORCE` its requests get 503 `FLOW_UNAVAILABLE`.

#### A setting that cannot be read

This happens when a newer guardian-server sends something that this SDK does not know, such as a new mode. **Changed:** before, it rejected the whole answer, so that no flow got any update, and nobody could switch off another flow in an emergency.

- **The flow keeps its last setting that could be read.** It is also in the saved flows, so it is still there after a restart, whether guardian-server answers or not. The flow goes on as before, and no change in the console reaches it until its setting can be read. Then it can also be switched off again.
- **Without such a setting, the flow is not enforced here.** Guardian knows neither whether it is switched on nor its mode, and to enforce a flow that nobody wants enforced would be worse. Its requests pass, and nothing counts them.
- **Both are loud:** an error in the log, `unreadableSettings` in the health, and the metric `guardian_unreadable_settings` with the label `effect`, which is `last_setting` or `unprotected`.
- **Versions of the new setting are loaded** when their IDs can be read, because a service with a newer SDK may start runs with them.
- **All other flows are up to date.** Only when the ID of a flow cannot be read, the whole answer is rejected, because every flow could be meant.
- After a start with saved flows, the first request to guardian-server has no `If-None-Match`. Otherwise an application whose SDK was just updated would go on with the old setting, because "nothing changed" since it was saved.

**Rejected:** apply the parts of the setting that can be read, such as `enabled: false`. A field that this SDK does not know could change what they mean.

#### Which versions are loaded when

A run can last 30 days, so a flow that changes often has many versions in use. Loading all of them took 72.6 MB for 50 flows with 100 versions.

| Versions | Loaded |
|---|---|
| The published one, the one that waits, and the one before the published one | Before the application starts, and with every change |
| Older ones, which only runs in progress have | In the background, at a random moment in the first 10 seconds after the start |
| Those that no run can have any more. The server no longer names them | Never. They are forgotten |

- **No request waits.** A request whose run has an older version that is not there yet gets 503 `FLOW_UNAVAILABLE`, and Guardian loads the older versions at once, not at the random moment.
- **What this costs:** in these seconds, Guardian does not know stages that only older versions have. A request to such a stage passes unchecked when no other version has it. The published version has already given up its protection, so this is better than a longer start.
- The settings can change while the versions are loaded. The server then leaves out a version, and the SDK asks for the settings again, up to 3 times.
- `If-None-Match` is only sent when all versions are there. guardian-server uses it to show which instances are up to date.

**Memory:** expressions with the same text are compiled once and shared. 50 flows with 20 versions of 15 stages then need 15 to 25 MB. Only when each version changes every expression, it is 166 MB. **Rejected:** compiling older versions when a request needs them. It would only help in this unlikely case, and the first request would wait for the compiler.

**Redis is optional.** Without properties for `guardian.redis`, everything that only uses `CLIENT` works, and nothing is reported. A stage needs Redis when its run can be there before or after it, when it is a last one with `SERVER`, or when it uses a lookup. If such a stage of this service is delivered without Redis being configured:

- The log has an error that names the flow, the stages and the missing properties.
- In `ENFORCE`, these stages answer 503 `FLOW_UNAVAILABLE`, as if Redis were down. All other stages and flows work.
- New runs do **not** use the version before it. Its rules would be older, but the mistake is in the configuration of this application.

### 5. New versions across services

A flow can span services. If service A starts a run on version 2 before service B has loaded version 2, B cannot check that run.

**Agreed:** a new version waits until every connected instance has it, and the server decides when that is. Every answer says which version new runs use now, and which one waits.

| Field of a flow | Meaning |
|---|---|
| `publishedVersionId` | New runs use it now. Null while the first version of a flow waits: the flow does not run, and nothing is checked in any mode |
| `nextVersionId` | Waits. The SDK loads it, says whether it can use it, and never starts a run with it |
| `previousVersionId` | New runs use it when this application cannot use the published version |

**What an instance does for a version that waits:**

1. It loads the version with the next refresh, and reports whether it can use it ([decision 39](#39-what-an-instance-reports)).
2. It asks once more within a second, with the new `If-None-Match`. This tells the server that the version is there. Without it, every start would take one more interval. The pause is random, because all instances can get here at the same moment. It happens once for each change of the settings, so a proxy that removes the header causes no loop.
3. It then asks every 3 to 5 seconds, until the version starts or for 5 minutes. See [below](#asking-more-often-while-a-version-waits).
4. The server starts the version, and each instance sees that with its next refresh. It asks once more within a second, so that the server knows it too. **A request whose run already has the version makes an instance refresh within 5 seconds,** also when it no longer asks often, because such a run proves that the version has started somewhere.

**A version that waits changes nothing for requests.** Its stages are not looked at, it never causes a 503, and when this application cannot use it, the log only has a warning. Only a run that already has the version is checked with it, because another instance has started that run.

**Instances switch up to 5 seconds apart,** and up to 30 seconds when the version has waited for more than 5 minutes, or when guardian-server does not answer in between. They do not have to agree on a moment:

| A request in this time | What happens |
|---|---|
| Has a run of the version before, at any instance | The run keeps its version, so nothing changes |
| Has a run of the new version, at an instance that has not switched | Is checked with the new version, which every instance has loaded |
| Has a run of the version before, at a stage that only the new version has | Passes at an instance that has not switched, and gets `FLOW_RUN_NOT_FOUND` at one that has |
| Belongs to the first version of a flow, at an instance that has not switched | Passes without a check, and the run does not move on. [This needs `MONITOR`](#the-first-version-of-a-flow) |

**A request that is a stage in the version for new runs never passes unchecked.** A run of an older version may not know this stage. The request then gets `FLOW_RUN_NOT_FOUND`, and the log says that the run is from an older version. Otherwise somebody could keep a run from before a publication, and use the endpoint that was just protected. So a publication that adds a stage can block users who are in the middle of a flow, when the application already sends them to the new stage.

**Somebody can start a version anyway** in the console, for example because one instance hangs. Then a run can reach an instance that does not have its version yet. In `ENFORCE` it gets 503 `FLOW_UNAVAILABLE`, the instance refreshes at once in the background, and the client can try again.

**The exception is a version that does not exist any more,** for example after somebody restored an older database of guardian-server. No retry will help, so the run counts as missing: the user gets `FLOW_RUN_NOT_FOUND` and starts again. The instance can tell the two apart by time. When a run started more than 5 seconds before the last successful refresh began, that refresh would have named its version. The 5 seconds are for clocks that differ. The cookie that only refers to a run in Redis has the start of the run too. Versions have random IDs for the same reason: a restored database gives the next version an ID that no old cookie has.

**Mode, and on or off,** apply at once. A stricter mode that is published together with a version waits with it.

**Changed:** before, new runs used a version 60 seconds after it was published, on every instance at the same moment. An instance that could not reach guardian-server in this minute did not have the version, and nobody noticed. And everybody else always waited for a minute, although all instances have a version after about 30 seconds.

**How long it takes,** with a real guardian-server, two instances and a refresh interval of 30 seconds. Each time is the median of 10 publications, and the longest one:

| | Before | Now |
|---|---|---|
| From the publication to the start | 24, at most 30 seconds | 23, at most 28 |
| From the start until both instances check with the version | 15, at most 25 | 2.6, at most 4.8 |
| From then until the server knows it | 23, at most 27 | 0.5, at most 1.1 |
| From the publication until both instances check | 38, at most 53 | 26, at most 31 |

"Before" is the time before an instance [asked more often](#asking-more-often-while-a-version-waits). The first row is nearly all of the time now: until every instance has noticed the publication with its usual refresh. None of 164,000 requests of users who did everything right failed, although they changed between the instances at every step.

**Cost:** one instance that cannot use a version stops its start for all others. The console names it, and somebody decides. Going back to an older version is not affected, because every instance reports that it still has it.

#### Asking more often while a version waits

**Changed:** before, an instance noticed the start of a version with its usual refresh, up to 30 seconds later, and the server heard of it after 30 more. Somebody who tried a request when the console said "started" found that nothing was blocked, and thought that Guardian was broken.

| Rule | Reason |
|---|---|
| A pause of 3 to 5 seconds, a new random one each time | guardian-server looks every 2 seconds whether a version can start. Shorter pauses would save little time. The random part keeps many instances apart, also when all of them see the version at the same moment |
| For 5 minutes, counted from when this instance first saw the version | After that, guardian-server also looks less often, and mostly somebody has to do something. A change to another flow does not start the time again. A newer version does, and so does the same one after its publication was cancelled |
| Only for a version that this instance can use | The others do not start before the application or the version changes |
| Not after a refresh or a report that failed | A server that is away or has too much to do gets the usual 24 to 30 seconds. The next refresh that succeeds makes the instance ask often again |
| Never more than one early refresh is planned, and every refresh replaces it | Otherwise the reasons for a refresh would add up |

**What it costs guardian-server,** with 200 instances of one service:

| | Requests a second |
|---|---|
| Nothing waits | 7 |
| A version waits | 57, nearly all of them without a change and without content |
| The seconds after its start, when every instance loads the new settings and confirms them | About 80 |

guardian-server has no limit for the number of requests of an SDK. It refuses them when they waited 2 seconds for a thread, and by its own measurements, one server with a single CPU answers 600 in a second. With many more instances, the pauses get longer by themselves, because a refused request counts as one that failed.

**Rejected:** a request that guardian-server only answers when something changes. Every instance would hold a connection and a thread there. **Rejected:** asking more often all the time. It would find a publication earlier, but cost seven times as many requests on every day without one.

#### The first version of a flow

**It belongs in `MONITOR`.** In `ENFORCE`, it blocks people who did nothing wrong, because they are in the middle of the flow when it starts:

- Somebody did the first step before the start, or at an instance that has not switched. They have no run, so their second step is refused.
- Somebody did the first step at an instance that has switched, and the second one at an instance that has not. The second step passes without a check, and the run does not move on. The third step is then out of order.

`MONITOR` reports these people as "would block" and lets them pass. This can go on for as long as the time limits of the stages allow somebody to be in the middle.

**Rejected:** an instance that has not switched continues a run of the first version that the client sends. This only solves the second case, so the first version would still need `MONITOR`.

## Rules of a flow

### 6. Values in expressions

The server fixes the names: `request.method`, `path`, `segments`, `headers`, `query`, `body`, and `response.statusCode`, `headers`, `body`. The console already relies on the rules marked with †.

**Principle:** an expression sees what Spring gives to the handler. Every difference between the two is a way around the checks. The cases below were tried with Spring Boot 3.5.16 and 4.2.1.

| Value | Agreed |
|---|---|
| `method` | Upper case. **`HEAD` appears as `GET`**, because Spring serves it with the handler for `GET` |
| `path` | Without the context path and query. Percent-encoding is decoded and path parameters are removed, one segment at a time. Repeated slashes count as one, and a trailing slash is removed. An encoded slash stays `%2F`. **A path with `.` or `..` is an expression error** |
| `segments` | The parts of `path` as a list of texts, so that a check can take the ID out of a path: `/trips/7/payment` gives `["trips", "7", "payment"]`, and `/` an empty list. A part that the path does not have is an expression error. `path-examples.json` says how paths are read, for both sides |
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
| `//payments` | 404, but a servlet of its own answers, and so does Spring with `ant_path_matcher` | Repeated slashes count as one |
| `/x/../payments`, `/x/%2e%2e/payments` | The same | An error |
| `/PAYMENTS` | 404 | Nothing needed |
| `/pay/a%2Fb` | 400 from Tomcat, but it can be allowed | `%2F` stays visible |
| `?x=1` with `x=2` in a form | The handler receives `1,2` | `query` holds the same parameters |
| `?x=1` with `x=3` in a multipart body | The handler receives `3,1` | The same |
| `{"id":1,"id":2}` | The handler receives `2` | An error |
| `{"id":1}{"id":2}` | Boot 3.5 reads the first, Boot 4 answers 400 | An error |
| JSON in UTF-16 | Read normally | Read normally |
| `_method` and `X-HTTP-Method-Override` | Ignored, unless an application adds a filter | Guardian runs after such filters and sees the changed method |

**Paths with `..`:** Tomcat follows them when it looks for a servlet, and Spring does not when it looks for a handler. So nobody can say in the filter which handler comes. Browsers never send them. In `ENFORCE`, such a request is blocked when a matcher depends on its path.

**Reading must not change the request.** In `MONITOR` too, the handler gets the same request as without Guardian:

- Guardian reads the fields of a form itself and keeps its bytes. A server would use up the body, and a webhook that checks a signature over it would find nothing. Exceptions are forms that are larger than `guardian.body.max-request-size` or come in chunks, and multipart bodies: when an expression reads one, a handler can still ask for its fields and parts, but not for its bytes.
- When a body breaks off, the handler gets what arrived and then the same error.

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

**One matcher that fails is enough, however the run is found.** Nobody knows then which stage the request is, although another stage matches. One version decides, and all of its matchers for this service have to work:

| The run comes from | The version that decides |
|---|---|
| The cookie | The one of the run |
| A lookup | The one of the run. The answer is the one for a missing run, unless the version for new runs has the same problem ([decision 30](#30-lookups)) |
| Nowhere, or a new run starts | The one for new runs |

A matcher that fails only in another version changes nothing. Otherwise a mistake that a new version corrects would block requests until the last run of the old version has ended. In `CONTEXT_ONLY`, the flow is left out for such a request, and its run stays where it is.

A matcher cannot block unrelated requests as long as it also tests the method or path: CEL evaluates `false && <error>` to `false`, in either order. A matcher that reads only the body can block them.

The server warns about such a matcher.

**The log names the part of a check that failed,** because a check often has several, joined with `&&`. It shows the text of this part from the console, never a value of the request. The name of the error in CEL, `OVERLOAD_NOT_FOUND`, told nobody that a text was mixed with a number, so the log says this in words. Comparing them with `==` is no error in CEL but false, and then the log says it too.

- Only checks of requests and responses have this. Matchers are false for almost every request, and there are hundreds of them. An expression that fails is always named, also a matcher or a lookup.
- The client does not see any of it.

### 8. Monitor and context-only modes

The enforcement mode belongs to the environment, and context propagation to the version. They are independent, and the specification leaves open how they combine.

| Mode | Checks | Blocks | Run moves on |
|---|---|---|---|
| `ENFORCE` | Yes | Yes | Only when everything passes |
| `MONITOR` | Yes | No | Always, to the stage that really happened |
| `CONTEXT_ONLY` | No | No | Always, to the stage that really happened |

**In `MONITOR` and `CONTEXT_ONLY`, Guardian never changes the response, also not when Guardian itself fails.** No request is blocked or answered with an error because of a missing Redis, a broken version, an unreadable cookie or a value that does not fit. A slow Redis can delay a request by the short limits of [decision 28](#28-failures-and-load), and not at all while Guardian pauses.

**Agreed:** in `MONITOR`, record on the run that it deviated, and report each violation once. When no run or more than one is found, report it and change nothing.

**Rejected:** never move after a violation. One skipped stage then makes all later stages report violations too, which hides the cause and makes `MONITOR` useless for deciding when to enforce.

An old cookie never brings a run back into Redis, also not in these modes. It is reported as a missing run. Otherwise it would count after a change to `ENFORCE`.

A mode can change while runs are in progress, and it applies to them at once.

**Changed: `ENFORCE` blocks a run that broke a rule in `MONITOR`, or moved on in `CONTEXT_ONLY`.** Before, only its next step was checked. A review paid 1 instead of 40 in `MONITOR`, and confirmed the booking after the change to `ENFORCE`.

- **The run has a mark,** in the cookie and in Redis. It gets one when a stage counts that `ENFORCE` would have blocked, and with every stage that counts in `CONTEXT_ONLY`, because nobody checked it. No later stage, storage or mode removes it.
- **It is a violation with its own reason, `before_enforce`,** in the log, the metrics and for a `FlowRefusalListener`. So an operator can tell these users from those who break a rule now. The client gets `FLOW_VIOLATION`, or `FLOW_RUN_NOT_FOUND` when a lookup found the run.
- **A new start gives a run without a mark.** In `MONITOR` and `CONTEXT_ONLY`, a first stage that has a connector from the stage before goes on with the old run, and with its mark.
- **A run that kept all rules in `MONITOR` goes on.** So `MONITOR` before `ENFORCE` is the way that disturbs the fewest users. After `CONTEXT_ONLY`, everybody in the middle of the flow has to start again.
- **A value that does not fit also gives a mark.** In `MONITOR`, `put` leaves it out instead of failing, and the run keeps the older value, such as an earlier price. In `ENFORCE` the handler would have failed.
- **In `MONITOR`, the mark is not reported again.** Each violation is reported once, as above. So `would_block` does not count the later requests of these runs.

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

A request can be a stage of several flows, such as `POST /payments` of a hotel flow and of a tour flow. Each of them checks it. The question is what a flow says when the user is not in it.

**Changed: a flow without a run blocks the request, unless somebody has decided that it shares its requests.** Before, any enforced flow with a run let the request pass. That was wrong: publishing a second flow with the same request, by another team or by mistake, opened the first one to everybody who starts the second. Now the version of a flow says `sharesRequests`, which is off when nobody sets it.

- **A flow that has a run always checks the request itself,** also when it shares. If it does not allow the request, the request is blocked. This includes a run that does not fit, for example one of an older version that does not have this stage.
- **A flow without a run blocks,** unless both of this is true:
  - The version that new runs use now has `sharesRequests`.
  - Another flow **stands in** for it. This flow is of the same project, is on, is in `ENFORCE`, allows the request, and has a run from **before** this request, found by the cookie or a lookup.
- **Starting a run does not count,** because anybody can start one. Two flows that both share and both have no run block together, so they can never excuse each other.
- **Only a flow in `ENFORCE` stands in.** Otherwise anybody could walk through a flow that nothing checks to get past one that is checked. So publishing a flow in `MONITOR` or `CONTEXT_ONLY` never changes whether a request is blocked.
- **The flow that stands in does not need `sharesRequests`.** The setting says what a flow gives up, not what it takes.
- **The project counts, not the name.** People who can change one flow of a project can change the others too. When a flow moves to another project, this counts from the next refresh on.

| The flow without a fitting run | Another flow | Result |
|---|---|---|
| Shares, no run | Same project, `ENFORCE`, has a run from before and allows | Passes |
| Shares, no run | The same, but of another project | Blocked |
| Shares, no run | The same, but `MONITOR`, `CONTEXT_ONLY` or off | Blocked |
| Shares, no run | Has no run either, or starts one with this request | Blocked |
| Shares, no run | Has a run, but does not allow the request | Blocked |
| Does not share, no run | Anything | Blocked |
| Has a run that does not fit | Anything | Blocked |

A finished or expired run counts as no run. So do an old cookie of a run that the store knows better, a cookie that cannot be read, and a run of another user.

**`MONITOR` reports what would be blocked if this flow were enforced and all others stayed as they are.** So two flows that share a request and are both in `MONITOR` report `would_block` for each other's users, because neither of them stands in yet. These reports end when both are enforced. [Flows that share a request](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/change-the-mode.md#flows-that-share-a-request) says how.

A flow that leaves a request to another one says nothing about it, neither in the log nor in the metrics.

`sharing-examples.json` has these cases with their steps. An SDK in another language can run them too.

The handler runs once. Runs with server-side storage are locked in the order of their flow IDs, so that two requests cannot wait for each other. They are saved one after another and not as one transaction. If one fails, the others stay saved and the failure is reported.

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
| 409 | `FLOW_RUN_NOT_FOUND` | No run, one that has expired or ended, or more than one possible run |
| 409 | `FLOW_RUN_OUTDATED` | An older state of a run in server-side storage, which has certainly moved on or ended since then |
| 409 | `FLOW_RUN_BUSY` | Another request for this run is being handled |
| 413 | `FLOW_BODY_TOO_LARGE` | See decision 16 |
| 503 | `FLOW_UNAVAILABLE` | The stage needs Redis and it is not available, the version is not loaded yet, or Guardian itself has a defect |

A cookie that was changed, has expired or comes from elsewhere always gets `FLOW_RUN_NOT_FOUND`. The reason is only in the log, without the content.

**Changed: a step that is already done has its own code, `FLOW_RUN_OUTDATED`.** Before, it was `FLOW_RUN_NOT_FOUND` with "Start again". A customer whose response got lost sent the last step again, followed this advice and paid twice.

- **Only the answer is different, never the decision.** It counts as no run: a first stage begins a new one, and a flow that shares its requests gives way. With several flows, it only replaces `FLOW_RUN_NOT_FOUND`, and all other codes still come first.
- **Only when it is certain:** the marker of [decision 27](#27-old-cookies) has a higher visit number than the cookie. When the marker is gone or Redis has lost its data, nobody knows, and the answer is `FLOW_RUN_NOT_FOUND`. The text says "may", because another branch can have been taken, and because the tab can be old.
- **It tells nobody anything new.** Whoever has the cookie of a run may know that it moved on. The owner is checked before, so with the cookie of another user it is `FLOW_RUN_NOT_FOUND`. A lookup never gives this code. When one flow has an outdated run and the lookup of another is refused, the answer is `FLOW_RUN_OUTDATED` whether the lookup found a run or not, so it does not help with guessing.
- **What it does not cover:** a run that was in Redis before its last stage. It is deleted at its end, and the cookie only refers to it. So "done", "expired" and "lost" look the same. Telling them apart needs a note in Redis for each run that has ended, together with its owner. [When the last step comes twice](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/blocked-requests.md#when-the-last-step-comes-twice) tells applications to look for the result after both codes, and the text of `FLOW_RUN_NOT_FOUND` names all three cases: "This step has no beginning, took too long, or is already done. Check that before you start again." It is the same in every case, so it tells nobody whether there was a run.

Only `ENFORCE` blocks. In the other modes the request continues, and the context is empty when the run cannot be read.

### 13. Context in application code

**Agreed:** an injectable `FlowContext`.

```java
flowContext.put("bookingId", booking.id());
long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
```

- `put` applies to every run of the current request. The context keys of the stage then decide what is kept.
- `get` returns a value when all runs of the request agree on it, and fails when they differ. `runs()` gives access to each run.
- Allowed values are text, booleans, numbers, lists and maps with text keys. Anything else fails at `put`. A context key names a top-level value.
- A value that does not fit is refused, see [decision 20](#20-context-too-large).
- In `MONITOR` and `CONTEXT_ONLY`, `put` never throws. A value that is not allowed or does not fit is left out, and an error in the log says so.
- For a request that no flow covers, `put` has no effect and `get` returns nothing, so the same code works without Guardian.
- It works on the request thread. Other threads do not see it.
- `put` fails after the response is on its way, because the value could not be kept any more.
- Numbers keep their value. A decimal number that a double cannot hold exactly is refused, and so are other types such as `UUID` or a date. The message says to store a text.
- When enforced flows and others apply, only the enforced ones can make `get` or `put` fail, and their value counts.
- The bean always exists, also with `guardian.enabled=false` ([decision 41](#41-switching-guardian-off)).

### 14. Requests at the same time

**Agreed:** the lock exists only when the run is in Redis before or after the stage.

| Run before → after the stage | Two requests at the same time |
|---|---|
| `CLIENT` → `CLIENT`, or `CLIENT` → last stage without `SERVER` | Both can pass. Redis is not used, and nothing else could notice |
| All others | The second one is rejected at once with `FLOW_RUN_BUSY` |

- The lock is held for as long as the handler runs, for 30 seconds at a time with renewal every 10 seconds, and for one hour at most. When saving, one Lua script checks the owner of the lock, the revision and the [visit number](#27-old-cookies).
- Everything that needs no Redis is checked before the lock is taken: the cookie, the connector, timing and the request check. So a request that would be rejected anyway writes nothing.
- When a run moves from the cookie to Redis, a lock is written before the handler has succeeded. It is one small key for each request that is being handled, and it disappears with it. The first stage takes a lock too when its run begins in Redis. This proves that Redis accepts writes before the handler does something that cannot be saved.
- When Redis locks a run but its answer comes too late, the request is blocked. Guardian ends this lock at once if it can. Otherwise the user can try again when it ends, after 30 seconds at the latest.

**Rejected:** let the second request wait. After a double click it would be rejected anyway, because the stage is already done.

**The documentation has to say:**

- Between two `CLIENT` stages, parallel and repeated requests can both pass. A stage that must count once needs `SERVER` on itself, also when it is the last one, or on every stage before it.
- The lock does not make business logic run exactly once. If an instance stops between the handler and saving, the stage can be repeated. Applications that call external systems still need their own idempotency keys.

### 15. Failure after the handler ran

The payment went through, and then Redis fails or the lock is lost before Guardian saves the run.

**Agreed:** return the original response, leave the run where it was, and report an error. The next stage is then rejected as out of order.

When Redis does not answer in time, it may have saved the run all the same. Saving is therefore tried once more. The script recognises its own first attempt and answers with success, so nothing counts twice. For this, the lock keeps the name of its last owner for 5 seconds.

The script begins with a delete. After that, Redis accepts the rest of it even when its memory is full, so a run that has its lock can still be saved.

**Rejected:** return an error. A client is likely to retry on an error, which can charge the customer twice. That is worse than a flow that has to be started again.

### 16. Body size and streaming

**Agreed:**

- Read a request body only when an expression reads `request.body`, and keep up to 256 KiB. In `ENFORCE`, answer 413 for a larger one.
- What a response check reads of the request body is read before the handler, because the handler uses the body up.
- Hold back the response of a protected request up to 256 KiB, because the cookie has to be sent before the body. For a larger one, decide at that point. If the response check reads `response.body`, the stage is not done.
- Support asynchronous handlers. Do not support endless responses on a stage. **Server-sent events** and `application/x-ndjson` are an exception, because in `MONITOR` too they would otherwise never arrive: the first part ends the holding, and Guardian decides at that point.
- Only the thread of the request adds cookies while it is still in the filters (below).
- Both limits are configurable: `guardian.body.max-request-size` and `guardian.body.max-response-size`.

The limit was 1 MiB at first. It is lower now because the cost of an expression grows with the size of the body ([decision 28](#28-failures-and-load)).

**Handlers that answer on another thread.** The response of a server is not made for two threads. When a handler calls `startAsync()` and another thread calls `complete()`, the request thread can still be in the filters outside of Guardian, where Spring Security adds its headers. When two threads add a header at exactly the same moment, one of them gets lost or damaged in about 1 of 2,200 attempts, with Tomcat 10.1 and 11.

| Moment | What Guardian does |
|---|---|
| `complete()` while the request thread is in the application or in a filter | The request thread sends the response and completes, as soon as it leaves the application or the filters. Nobody waits |
| `complete()` afterwards | The calling thread does it |
| The first event, or more than fits into memory, while the request thread is in a filter outside of Guardian | The writing thread waits until it has left, at most 5 seconds |
| The same while the request thread is still in the application | The writing thread goes on, because the request thread may wait for it |

A first filter with the highest precedence notices when all others are done. No filter runs more often than without Guardian.

**What remains:**

- In the last row of the table, a filter *behind* Guardian that adds a header at the same moment can damage a header. Without Guardian, the same filter already races with the thread that sends the response.
- Another filter with the highest precedence can be outside of the first filter of Guardian. The same is true for parts of the server, such as a valve that adds headers.

**Rejected:** come back with a dispatch, and add the cookies there. It would be safe, but all filters would run once more. Many applications find their user in a filter that does not run then, so Spring Security would answer 403 after the handler has done its work.

### 17. Place in the filter chain

**Agreed:** after Spring Security. Requests that are not allowed anyway never reach Guardian, and the signed-in user is known.

## Runs and cookies

### 18. Starting a flow again

A user double-clicks, reloads, or opens a second tab. Every start creates a run.

**Agreed:** every flow has its own cookie, `__Host-guardian-{flow_id}`. A new run replaces the older run of the same flow in it. A replaced run in Redis stays there until it expires, so a lookup, for example from a payment webhook, still finds it.

- Parallel responses of different flows cannot overwrite each other.
- The flow ID is also inside the encrypted content. A cookie under the name of another flow is refused.
- `Secure`, `HttpOnly`, `SameSite=Lax`, `Path=/`, no domain.

**Services under different host names** cannot share such a cookie. We recommend one host name for all services of a flow, for example behind a gateway. Where this is not possible, `guardian.cookie.domain` sets a domain, and the name starts with `__Secure-` instead, because browsers accept `__Host-` only without a domain. The cost: every host below this domain can set the cookie too, for example one with a run of its own (login CSRF with a flow). The content stays protected. This is why it is not the default.

**How long the browser keeps it:** a cookie that contains the run, until the run expires. A reference to a run in Redis has no expiry of its own, because a webhook can move the run on and extend it without the browser. Redis decides. The browser keeps the reference for the longest way through the remaining `SERVER` stages, and until the [end of the run](#24-stage-ttl) at most.

**Cost:** with two bookings in two tabs, only the newer one can continue through the cookie.

**Rejected:** keep several runs and choose the one whose `requestValidator` passes. This supports two tabs, but only for flows that compare something like a booking ID. All others would fail after a double click.

### 19. Lost responses

The stage succeeded, but the browser never received the new cookie.

| Run before → after | What the user can do |
|---|---|
| `CLIENT` → `CLIENT` | Repeat the stage. The cookie before it still works |
| `SERVER` → `SERVER` | Continue. The reference still names the run, and Redis knows its state |
| `CLIENT` → `SERVER` | Start again. The old cookie is worthless now, and must be. A later stage with a lookup also finds the run |
| `SERVER` → `CLIENT` | Start again. The run was only in the lost cookie |

So after a payment, the run should stay in `SERVER`. *Verify payment* → `CLIENT` in the example of the specification loses the run when this one response is lost.

**A reference contains the run ID and the flow version, and no revision that is compared.** The version of a run never changes. With it, Guardian knows without Redis whether the request is a stage of this run at all.

 The specification puts the revision into it. This would break flows in which a webhook moves the run on: the browser still has the revision from before the webhook, and its next request would be rejected. Nothing is lost without it, because a reference always means the current state in Redis, and an older state cannot be named. The revision is still checked when saving.

### 20. Context too large

**Agreed:** `put` fails at once when the values that the stage keeps do not fit. Context is never cut off, and never moves to Redis on its own. Otherwise an attacker could fill Redis with long values.

| Storage after the stage | Limit | Room for the context |
|---|---|---|
| `CLIENT` | 3,800 characters for the name and value of the cookie | About 2,500 bytes of JSON |
| `SERVER` | 16 KB, configurable | 16 KB |

- Only the values to keep count. When several flows apply, the value has to fit into each.
- The message names the flow, the stage, the size of each key, the limit, and what to do: keep fewer values, store an ID instead of the data, or use `SERVER`. It never contains a value.
- `put` belongs before an irreversible step such as a payment, because the exception ends the handler. The documentation says so.
- In `MONITOR` and `CONTEXT_ONLY` nothing is thrown ([decision 13](#13-context-in-application-code)).

**All cookies together:** a web server refuses a request whose headers are too long, before any filter runs. Tomcat does so from 8 KB. Every request of that user then fails, and Guardian cannot repair it. A flow that has to be started again is bad, but an application that a user cannot reach any more is far worse. Two limits therefore apply before a cookie is set:

| Limit | Default | Property |
|---|---|---|
| All cookies of Guardian together, names and values | 4,096 characters | `guardian.cookie.max-total-size` |
| All headers of the next request | 7 KB | `guardian.cookie.max-request-headers-size` |

The headers of the next request are estimated from those of the current one: with the new cookie in place of the old one, and without the cookies that the response removes.

1. When the new cookie does not fit, the response removes the cookies of other flows, the largest first, until it does. A warning in the log names the flows. The user has to start them again.
2. When it still does not fit, the cookie is not set, and the old one of this flow is removed. An error in the log says how long the headers are, and what to do: keep less context, use `SERVER`, or make the cookies of the application smaller.

This is the same in every mode, because in `MONITOR` too the application has to stay reachable.

**Rejected:** let `put` fail in this case. It would depend on what else the user did in the last 24 hours, so no developer would see it in a test, and the user could do nothing about it.

The limits cannot hold when several responses arrive at the same time, or when the application sets cookies of its own later. Flows that share a browser should therefore keep their context small or use `SERVER`, whose reference has about 400 characters.

### 21. Shared keys

All services of a flow need the same key within an environment. It must not be the HMAC secret of a service.

**Agreed:** one key for each key ID, from the deployment configuration.

```properties
guardian.keys.k1=<base64 of 32 random bytes>
guardian.active-key-id=k1
```

`guardian.active-key-id` is only needed when there is more than one key.

**Derived keys.** The configured key is never used directly. HKDF-SHA-512 (RFC 5869) derives a key for each purpose: `cookie`, `run`, `index` and `configuration`. The purpose, the environment ID and the audience ID go into it, so that two different combinations never give the same input. Java 17 has no HKDF, so it is written with the HMAC of the JDK, in a few lines. The RFC has no vectors for SHA-512. The tests use its inputs, with results from a separate implementation in Python.

| Input of HKDF | Value |
|---|---|
| Salt | The text `guardian-java-sdk/1` |
| Info | The purpose and the environment ID as text, each after its length, then a byte that says whether there is an audience, and the audience after its length |
| Length | 64 bytes for `cookie` and `run`, 32 for `configuration`, 6 for `fingerprint` |

**Rotation without interruption:**

1. Add the new key to every service. It is accepted, but not used yet.
2. When every instance has it, set `guardian.active-key-id` to it.
3. Remove the old key when nothing uses it any more: after 24 hours for flows with only `CLIENT`, otherwise after the longest time that a run can stay in Redis.

**The metric `guardian_keys` says when a step is complete.** It has the ID and the fingerprint of every key that an instance accepts, and which one is active. Before, only the log at the start had this, and nobody reads the logs of 200 instances before the second step. [The guide](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/replace-the-key.md) has the queries.

A cookie names its key ID. Only this key is tried. A lookup asks for the hash of every accepted key.

**Refused at the start,** with a message that does not contain the key:

- Not exactly 32 bytes
- Not random. A random key fails these checks by chance with a probability of about 2⁻⁴⁶:
  - Fewer than 16 different bytes, such as zeros
  - Bytes that count up or down in equal steps, as in many examples
  - Only printable characters of ASCII (0x20 to 0x7E). Somebody typed such a key, or encoded a text such as `0123456789abcdef0123456789abcdef`, which has 16 different bytes
- The same as `guardian.credential-secret`, or as another key

A missing key stops the start too. Almost every flow needs one, and a flow can be published at any time.

**Different keys in two services** make every cookie of the other one unreadable, which looks like an attack. The log at the start and the health information therefore show the first 8 characters of a value that is derived from each key with the purpose `fingerprint`. They can be compared, and reveal nothing about a random key.

**Local development:** `__Host-` cookies need HTTPS. `guardian.cookie.secure=false` allows plain HTTP under the name `guardian-{flow_id}`.

### 22. Types in lookups

**Agreed:** types are compared strictly. The number `12345` in a JSON body does not match the text `"12345"` from a query parameter. An expression converts explicitly, as in `string(context.bookingId)`. Integers of all Java types are equal, and null, doubles and nested values are not allowed. In CEL, `12345 == "12345"` is also false.

One missing value makes the whole expression an error, also for its other groups. If a value is optional, the expression has to test for it.

### 23. Who a run belongs to

A run ID in an encrypted cookie does not prove who the user is, and an index match is not authentication. So a stolen cookie of one user works for another.

**Agreed:** this is optional. Without it, runs belong to nobody.

- With Spring Security, `guardian.run.owner=authenticated-user` uses the name of the signed-in user. No code is needed.
- For everything else, an application provides a `RunOwnerProvider` bean. The bean alone switches it on.

The rules are the same for both, and for both storages:

| The run belongs to | The request comes from | With the cookie | Through a lookup |
|---|---|---|---|
| Nobody | Nobody | Allowed, stays with nobody | Allowed, stays with nobody |
| Nobody | A | Allowed, belongs to A when the stage is done | Allowed, stays with nobody |
| A | A | Allowed | Allowed |
| A | B | No run | No run |
| A | Nobody | No run | Allowed |

- **A run takes the first user whose stage is done,** so a user can sign in halfway. With `CLIENT`, a cookie from before that still belongs to nobody. A flow that needs an owner should start after signing in.
- **A lookup never gives a run to anybody,** because an index match is not authentication. Otherwise somebody who guesses a value could take the run away from its user.
- **A webhook has no user,** so a lookup without one is allowed. A signed-in user who finds the run of somebody else gets the same as for no run. Lookups exist for systems without a user. A user who has the value of another one either guessed it or received it from them, and neither makes it their run. A webhook that signs in as a technical user counts as another user, so its application needs a `RunOwnerProvider` that returns nobody for it.
- **"No run" is the whole answer.** The client gets `FLOW_RUN_NOT_FOUND`, also while a request of the owner is being handled. When the request is the first stage, it starts a new run. Metrics, listeners and the log have the reason `OWNER`, and never the name.
- **It holds in every mode.** The owner decides which run a request belongs to, not whether a stage may follow. So in `MONITOR` and `CONTEXT_ONLY` too, a request of B does not see the context of A and does not move the run. It is never blocked.
- **Two users at the same moment:** a run in Redis is locked while its stage is handled, and it is saved with its owner under this lock. The second request is refused as busy, and afterwards it finds a run that belongs to somebody else. With `CLIENT` both have a copy of the cookie, and each copy gets its own owner.
- **Signing out** makes the run unreachable until the same user signs in again.
- When the application cannot say who sent a request, because its provider fails, the flow cannot be checked. That is `UNAVAILABLE`, and not "nobody".

**How it is stored:** the first 16 bytes of the SHA-256 of the name, inside the encrypted run. The name itself would need more room in the cookie when it is long. It is compared in constant time. A run without an owner looks exactly as before, so the feature costs nothing when it is off.

**What is accepted:** the owner of a run in Redis is only known after it was locked and decrypted. Somebody with a stolen cookie can therefore make the real user see `FLOW_RUN_BUSY` for a moment, as before.

**Turning it on and off, and instances with both settings:**

| Situation | What happens |
|---|---|
| Turned on | Runs from before belong to nobody. Each takes the first user whose stage is done |
| Turned off | Runs keep their owner, but nobody compares it. When it is turned on again, they are protected again |
| Both at the same time, such as during a deployment, or when one service of a flow forgot the setting | Instances without the setting keep the owner of a run unchanged and let everybody use it. The log of each warns once for each flow |

Refusing runs with an owner where it is off was rejected: every deployment that turns it on would throw users out of their flows. An SDK from before this decision ignores the owner and drops it when it saves the run. So update all services first, and turn it on afterwards.

**After Spring Security:** Guardian can only see a user whom Spring Security has found before. With `authenticated-user`, the application does not start when the filter of Spring Security is missing, switched off, or not before the one of Guardian. Otherwise everybody would be nobody. The owner is read once, before the handler. When an asynchronous request comes back, it is not read again.

**Rejected:**

- The session ID as the owner. It changes when a user signs in.
- Reading the owner after the handler, so that a login request itself could be the stage that gives the run to a user. Handlers that change the user for other reasons would then give runs away.

### 24. Stage TTL

**Agreed:** the TTL stays required on every stage except the last ones. This makes it certain that every run expires. A version without it cannot be used ([decision 4](#4-outdated-or-broken-configuration)).

- **A run ends at the latest 30 days after it started,** whatever its stages say. The start time is part of the run. Without this limit, a loop could renew a run for years, and every instance would have to keep every old version of a flow. The number is fixed, because all services have to agree on it.
- A stage with `CLIENT` has a TTL of at most 24 hours.
- **A run stays in a cookie for 24 hours at most.** The time when it entered the cookie is part of the content, and no stage renews it. [Decision 27](#27-old-cookies) makes this shorter where the flow allows it.
- For a run in Redis, Redis provides the time. For a run in a cookie, the instance does.
- The clocks of instances have to be synchronised. The expiry of every run tolerates a difference of 5 seconds in the favour of the user.
- **`delay_min_ms` and `delay_max_ms` tolerate it only for a run in the cookie.** What counts is where the run is before the stage, for each flow of a request on its own:

  | The run is before the stage | Tolerance |
  |---|---|
  | In Redis (`SERVER`) | None, because only the clock of Redis counts |
  | In the cookie (`CLIENT`), also when the stage moves it to Redis | 5 seconds, in the favour of the user |

  So a minimum of up to 5 seconds has no effect after a `CLIENT` stage. guardian-server warns about it. Use `SERVER` in the stage before, or a longer time.
- **Changed:** before, the delays of a run in Redis tolerated 5 seconds too. No clocks differ there, and a short minimum had no effect without anybody knowing. When the clock of Redis goes back, for example after a failover, no time has passed, so a stage without a minimum is never too early.
- The answers of guardian-server contain its time. A difference of more than 5 seconds is a warning in the log.
- An expired run is reported as expired in the log, and as not found to the client.

### 25. Environments and audiences

A staging cookie must not work in production, and two teams that share a staging environment must not find each other's runs.

**Agreed:**

- Use different keys in every environment (decision 21), so that a cookie or an index value from another environment is useless.
- Start every Redis key with the environment ID and the audience ID, so that environments and teams can share a Redis. Take the environment ID from the configuration that the server delivers. The keys are `guardian:{environment}:{audience}:lock|run|visit:{run ID}`.
- Write both into the run. If they do not match the instance, treat the run as not found.
- Show the environment and the audience in the health information. A misspelled audience ID is not an error: the instance silently uses the setting for the whole environment.

**Consequence:** a run cannot continue on an instance with another audience ID. When a flow spans several services, a team needs its own instance of each.

### 26. Encryption of the cookie

With `CLIENT` the cookie is the only place of a run, so everything depends on it.

**Agreed:** a JWE (RFC 7516) with `"alg":"dir"` and `"enc":"A256CBC-HS512"`, made and read by Nimbus JOSE JWT.

| | `dir` + `A256GCM` | `A256KW` + `A256GCM` | A derived key for each cookie + `A256GCM` | **`dir` + `A256CBC-HS512`** |
|---|---|---|---|---|
| Limit for one key | 2³² cookies, because the nonce is random and has 96 bits | None that matters: a new key for each cookie, wrapped without a nonce | None that matters | None that matters: the start value has 128 bits |
| After a repeated random value | The key for forging cookies is lost | The same, but only for one cookie | The same, but only for one cookie | Only shows whether two cookies begin the same |
| Standard | Yes | Yes | **No**, the derivation is our own | Yes, RFC 7518 |
| Characters for 200 and 2,700 bytes | 363 and 3,696 | 421 and 3,754 | Not measured | 409 and 3,737 |
| Encrypting and decrypting 2,700 bytes | 0.30 ms | 0.22 ms | Not measured | 0.11 ms |

- 2³² cookies are 100 per second for 16 months. `A256GCMKW` has the same limit, because it uses the same nonce for wrapping.
- `A256CBC-HS512` forgives the most mistakes, for example when a virtual machine is copied together with the state of its random number generator. It encrypts with 256 bits and authenticates with a separate key of 256 bits. HKDF gives it the 512 bits it needs.
- The known attacks on CBC need a system that decrypts before it authenticates. This standard authenticates first.

**Rules for reading:**

- Our code fixes the algorithm. The header must be exactly the one that we write, apart from the key ID. Anything else is refused before decryption, also `zip`: compression would reveal something about the content through its length.
- **Only one spelling is accepted.** Base64URL has unused bits at the end of a part, so a few cookies with one changed character mean the same bytes. In a test, Nimbus accepted 3 of 409 such changes. The content was the same in each case, but a cookie that is not exactly what we would write is refused.
- A cookie longer than 3,800 characters is refused before it is decoded.
- After decryption, the content has to name the format, the flow, the environment and the audience, and they have to fit.
- All failures give the same answer, and none of them reads Redis.

**A run in Redis is encrypted in the same way,** with a key of its own. So whoever can read Redis or a backup of it sees no values of users, and whoever can write to it cannot make up a run. Somebody who can write can still put back an older state of a run. A value from Redis is no valid cookie, because the keys differ.

### 27. Old cookies

Nobody can stop a browser from sending an old cookie again. The rule is: **a stage counts exactly once in a run when the run is in Redis before or after it.**

**The marker of the specification does not make this true.** It has the last revision, and an old cookie is refused when its revision is not higher. A program that tried every order of requests, with old cookies, expired runs and slow handlers, broke it in two ways:

| Attack | Why it works |
|---|---|
| *Create* → *Change* (both `CLIENT`, *Change* can repeat) → *Pay* (`SERVER`) → *Verify* (`CLIENT`). Then take the cookie from before *Pay*, repeat *Change* with it, and pay again | Each repetition raises the revision of the old cookie. Soon it is higher than the marker. A longer branch to *Pay* does the same without a loop |
| Send the old cookie to a slow `CLIENT` stage. While its handler runs, the marker expires. Then pay again with the new cookie | The time of the handler is not in the sum of the TTLs, so old cookies can live longer than the marker |

There is also a practical gap: a run that expires in Redis cannot leave a marker behind, because nothing runs at that moment.

**Agreed:** count the visits to Redis instead of comparing revisions, and give every cookie phase a fixed end.

- A run has a **visit number**. It starts at 0 and rises by one each time the run moves from the cookie to Redis. A cookie contains the number at the time it was written.
- A **cookie phase** begins when the run starts with `CLIENT` or moves from Redis to the cookie. Its end is fixed at that moment and copied into every later cookie of the phase: the longest way through the `CLIENT` stages from there, added up from their TTLs, and at most 24 hours. A loop counts as 24 hours.
- The **marker** has the visit number. It is written together with the run when it enters Redis, and not when it leaves. It is renewed whenever the run is saved in Redis or leaves it, and expires at the end of the latest phase or with the run, whichever is later. All decisions use the clock of Redis.

A run may move to Redis only when both are true:

1. The phase of the cookie has not ended, on the clock of Redis.
2. The marker has the same visit number as the cookie. No marker counts as 0.

Both are checked before the handler, together with taking the lock. The script that saves checks only the lock and the second rule again. A payment that took longer than the rest of the phase is therefore still saved. Renewing the lock also keeps the marker.

**Why this is enough:** all copies of a cookie phase have the same visit number and the same end. The first one that enters Redis raises the number, so no other one can follow. The marker stays until the phase has ended, and after that rule 1 refuses them. A cookie from after Redis has at least the number 1. When its marker is missing, Redis has lost data, and the cookie is refused.

The same program tried about 6,500 random flows of up to five stages. The marker of the specification failed in about 1,150 of them, and the visit number in none. The search was limited in depth and time, and handlers were slow only in `CLIENT` stages.

**The search is now a test,** `OldCookieSearchTest`. It runs the real scripts and the real code for requests, and adds slow handlers in all stages, instances that hang, clocks that differ by up to two minutes, and answers of Redis that get lost. Each build tries 9,000 orders of requests in 300 flows. A longer run with 600,000 in 20,000 flows found nothing either. When one of the rules is removed from a script, the test finds an attack within seconds. This is strong evidence and not a proof.

A flow needs a marker only when a `CLIENT` stage can lead to a `SERVER` stage.

**A last stage can use `SERVER` too.** Nothing of the run is needed after it, so its success leaves only the marker, with the visit number of the cookie plus one, until the phase of the cookie ends. It is as if the run had moved to the store and ended there at once. So the last stage counts exactly once, although the run was never in the store. Until the success there is only the lock, and a refused request does not even take that. When the run is on the server already, its end is certain anyway, and this setting changes nothing.

**When all stages after a `CLIENT` stage use `SERVER`, only one of them can be taken,** also when they are last ones. All of them need the same visit number, and the first success raises it.

**What the rule does not say,** and the documentation has to:

| Situation | Advice |
|---|---|
| **An old cookie has old values.** Somebody adds the price to the context, changes the basket, and pays with the cookie from before. The payment counts once, but with the old price | The payment has to use the price of the application, or the stage that sets the price uses `SERVER` |
| **An old cookie can take another branch.** *Create* leads to *Pay* (`SERVER`) and to *Cancel* (last stage). With `SERVER` only on *Pay*, somebody can pay and then cancel, or cancel and then pay | When only one branch may be taken, every branch uses `SERVER`, or the stage before them does |
| **Limits do not hold against old cookies in `CLIENT`.** `repeat_max` and `delay_min_ms` can be avoided by sending the cookie from before | A stage that checks a code or sends a message uses `SERVER` |
| **The rule counts successes in one run.** A new run can pay again, and so can a request whose success could not be saved | Business rules and idempotency keys stay with the application |
| **Redis can forget.** After a restart without saved data, a failover that lost the last writes, or evicted keys, an old cookie from before Redis works again until its phase ends. For the same reason, two requests can both get the lock around a failover | Use the `noeviction` policy, persistence and a replica |

### 28. Failures and load

Guardian must never be the reason why an application is down. The table in section I of the specification applies.

**Redis:**

- **Its own connection.** Guardian never uses `spring.data.redis` of the application on its own, so neither can use up the connections of the other. The properties below `guardian.redis` have the same names as those of Spring below `spring.data.redis`: `url`, `host`, `port`, `username`, `password`, `database`, `ssl` and `sentinel`. TLS, a user with a password and Sentinel are supported. Redis Cluster is not part of version 1.
- **Short limits:** 1 second to connect and 200 milliseconds for a command.
- **A pause:** after 5 failures in a row, Guardian does not ask Redis for 5 seconds, and stages that need it are treated as if it were down. Then one request tries again. During the pause nothing waits. Only saving ignores the pause, because its handler has already done its work. Without a connection, every request fails at once anyway, so the pause ends as soon as there is a new one.
- **A new connection** after 5 answers in a row that did not come. A firewall or a failover can drop a connection without telling anyone, and the operating system would only notice after minutes.
- **A new connection** also when Redis answers `READONLY`. After a failover, the old master is often a replica that still answers. The connection to it stays open, but no run could be saved until somebody restarts the application.
- **A start without Redis works.** The application waits about 2 seconds for the first connection and then starts with a warning. Guardian tries again every 5 seconds.
- **After an outage, stages work again within about 5 seconds.** Lettuce reconnects by itself after a short interruption, and sends again what Redis has not answered. After 2.5 to 5 seconds, Guardian takes over and connects itself, with a new pause of 2.5 to 5 seconds before each attempt. The random part keeps many instances from coming back at the same moment. The log has one warning of Guardian for each different problem, and normally one of Lettuce for the whole outage.

  **Changed:** before, Lettuce went on alone. It doubles its pause each time, up to 30 seconds, so after an outage of 20 seconds the stages were away for 16 more. It also wrote a warning for each attempt, often with a stack trace.
- **A host name that disappears can take longer,** for example the name of a stopped container. With Spring Boot 3.5, Java looks it up. It remembers for 10 seconds that a name is unknown, and an address for 30 seconds. Guardian does not change this, because it applies to the whole application. The security properties `networkaddress.cache.negative.ttl` and `networkaddress.cache.ttl` do. With Spring Boot 4, Lettuce asks the DNS server itself, and remembers an address for as long as the server says.
- One script does everything before the handler and one everything after it, so a request waits a few times and not for every step.
- **Every key of a run expires,** and it is written together with its expiry. Only [the saved configuration](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/server-side-storage.md#what-is-in-redis) stays. A run is stored only after the handler succeeded.

**Expressions.** A limit for the number of loops is not enough. Measured with CEL 0.16.0 on one computer:

| Expression | Body | Time |
|---|---|---|
| Regular expression over a text | 1 MiB | About 42 ms |
| 10 loops, each with a regular expression over the text | 1 MiB | 430 to 560 ms |
| 1,000 loops, each with a regular expression over the text | 64 KiB | 2.7 s |
| 9,000 loops, each searching the text | 1 MiB | Stopped after more than a minute |

So the caller, who chooses the body, could keep a CPU busy when a flow has such an expression. Regular expressions themselves are safe: their time grows only with the length of the text.

**Matchers run for every request of the application,** also for those that belong to no flow. With 750 of them this took 1.5 ms. Two things made it 0.07 ms:

- Each different matcher runs once for a request, however many versions have it.
- Before CEL, a simple test looks at the method and the path. In CEL, `false && x` is false whatever `x` is. So when a comparison of the method or the path fails, the whole matcher is false. The test only knows comparisons with a fixed text, and leaves everything else to CEL.

These tests use plain loops and no streams. With 50 flows and 200 connections, the streams made 146 KB of garbage for every request, six times as much as the application itself. Without them, a request that belongs to no flow takes 0.03 ms.

**Rejected:** an index of all paths, which would find the right matcher without looking at the others. It would save a part of the 0.07 ms and make the code harder to understand.

**An expression has a limit for its work, not for its time.** The same request always gets the same answer, on a slow computer too.

| What is counted | Work |
|---|---|
| A text that an operation or a function gets | 1 for each character, and 8 more |
| Any other value, and each value inside a list or map | 8 |
| A text for `matches()` | The same, times the number of steps in the compiled pattern |

- The limit is 7 million. It is checked after each step of an expression, and always before a text goes to a regular expression.
- Only values that are used count, and not the way to them: `request.body.id` costs as much as the ID.
- An expression that exceeds the limit has failed, with the rules of [decision 7](#7-expression-errors). The message in the log says so.

The most expensive expressions that we found, each with a body of 256 KiB, on one computer:

| Expression | Time |
|---|---|
| Regular expression with a pattern of 26 steps over the whole text | Up to 105 ms, from the slowest pattern that we found |
| Searching the text 26 times | 23 ms |
| Comparing long lists again and again | 60 ms |
| 9,000 texts that cannot be converted with `int()` | 144 ms |

**What the counter does not see,** and what limits it instead:

| Not seen | Limit |
|---|---|
| A pattern such as `((x{1000}){1000}){1000}` fills the memory when it is compiled | The size is estimated before, in the same way as in guardian-server. All patterns of an expression together can have 10,000 steps. A version with more cannot be used |
| A pattern that comes from the request can be far more expensive than its length | The pattern of `matches()` must be a text in the expression itself. A version with another one cannot be used |
| Failing conversions, as in the last row, cost more than their length | All loops of an expression together have at most 10,000 rounds |
| Building the values from JSON, before the expression runs | The body has at most 256 KiB |

**A defect in Guardian** must not break a request of the application. What happens depends on when it comes:

| When | What happens |
|---|---|
| Before the flows are asked, for example while deriving the keys | The request passes as if it belonged to no flow, in every mode. Nobody knows yet whether it does, and blocking all requests would take the application down |
| While one flow is asked, also when it cannot read the cookies or headers | `ENFORCE` answers 503, and `MONITOR` reports that it would. `CONTEXT_ONLY` is left out. This is also so while a request matcher is evaluated, for the same reason as in [decision 7](#7-expression-errors): otherwise whoever finds a request that breaks a matcher could pass every check. Other flows decide as usual |
| Afterwards, until the handler runs | The request belongs to a flow. When one of its flows is enforced, the answer is 503. Otherwise it passes, and its runs stay where they are |
| After the handler | The application's response is sent as it is, in every mode. The run does not move on, or the browser does not hear of it. Then the user has to start the flow again |
| While counting, measuring or telling somebody about a decision | Nothing, except that the number is missing |

- **Nothing that the client chooses is read before the flows are asked.** What fails there passes unchecked, so it must not depend on the request, only on the configuration, the clock, the keys and the metrics. The first flow that the request belongs to reads the cookies and the size of the headers. Both are read once, and when that fails, it fails for every flow of the request. Requests of no flow do not read them at all.
- **While a version waits** for all instances, its stages are the only other requests that read the cookies, because only a run says whether it has started elsewhere. Guardian compares their method and path first. When a matcher of such a version uses neither, all requests read them, and get 503 in `ENFORCE` when that fails.
- **One boundary before the handler and one after it.** Only what must go on when something next to it fails has one of its own: each flow, each lock, and the metrics.
- **Locks are released,** also when the defect came right after Redis gave the lock.
- **The application gets its whole request,** also when reading the body failed in the middle. Its own exceptions pass through unchanged. An asynchronous request that passed unchecked is not checked when it comes back, because its handler has done its work by then.
- **Some errors count too, and not only exceptions:** `LinkageError` and `StackOverflowError`. An application can bring a version of a library that does not fit, and Java reports this as `NoSuchMethodError`. After any other error, such as `OutOfMemoryError`, nobody can rely on anything, so Guardian does not catch it.
- **Work in the background goes on** after the same errors: refreshing the flows, the report about the instance, the saved flows, renewing locks, connecting to Redis, and the summaries in the log. Nothing would start it again otherwise, and an instance would keep old flows without anybody noticing.
- **It is visible.** The log has an error, at most 5 in a minute for the same defect. Requests that passed unchecked are in `guardian_requests_total` with `result="not_checked"` and `reason="unavailable"`, under the flow `unknown`. The metric is enough for an alert, so the health does not repeat it.

**In `ENFORCE`, `FlowContext.put` still throws,** also because of a defect. The run must not go on without the value, and the handler has to know. In the other modes, the value is left out.

**Rejected:** blocking every request while nobody knows whether it belongs to an enforced flow. It would protect the flows, but one wrong library would stop the whole application.

### 29. Coming back from another site

A payment page often sends the user back with a `POST` from its own site. Browsers leave out `SameSite=Lax` cookies then. The stage would find no run, and usually the session of the application is missing too.

**Agreed:** two ways, and a hint for whoever forgot about it.

| Run before the stage | Way |
|---|---|
| `SERVER`, recommended for payments | The stage uses `IDENTIFIER_ONLY` or `COOKIE_OR_IDENTIFIER`, and finds the run through the payment ID in the form. The browser still has its cookie, it only did not send it. The cookie refers to the run in Redis, so the next request of the user works |
| `CLIENT` | The address for the `POST` is not a stage. It answers with 303 to a `GET` of the application, and this `GET` is the stage. Browsers send `Lax` cookies with it. If the values of the form are needed, the application checks them first and passes on only an ID |

- In both cases the application has to check the signature of the payment provider. A lookup only says which run is meant, not who is calling ([decision 30](#30-lookups)).
- **The hint:** when a stage misses its cookie, and the browser says with `Sec-Fetch-Site: cross-site` that a `POST` came from another site, the log names this reason and both ways.

**Rejected:**

- `SameSite=None`, also as an option for one flow. Any other site could then send requests with the cookie of the user.
- A page from Guardian that sends the form again from the own site. It would answer in place of the application, breaks with a strict content security policy, and has to handle personal data.

### 30. Lookups

A webhook of a payment provider has no cookie. It says which payment it is about, and Guardian has to find the run of this payment. The stage before it says with `indexParams` by which values its run can be found, and the stage of the webhook says with `lookupParams` which values it looks for.

Anybody can send a request with a guessed value. A lookup must not make this useful.

**Who may bind a value to a run: only the application.** `indexParams` reads the context and nothing else. Only a handler puts values there, and they count only after its stage succeeded, for the run that the request had locked. No request can bind a value on its own.

An application must therefore only put values there that it created or received from the provider. If it copies a payment ID from a request without checking it, somebody can bind the payment of another user to their own run.

**Two runs with the same value: nobody gets either.** The request is treated as if there was no run, and the log says that there was more than one.

| Rejected | Why |
|---|---|
| The first run keeps the value | Whoever is first can lock out the real one |
| The last run takes the value | Whoever is last can take over the webhook of another user |

A user who starts a flow again leaves the replaced run in Redis until it expires. So a value has to be new for every run, such as the ID of a payment attempt. A booking ID is not.

**Somebody who guesses learns nothing.** These all get the same answer, 409 with `FLOW_RUN_NOT_FOUND`: no run, more than one run, a run in which another stage is next, one that is too early or too late, a failed request check, a request matcher that fails only in the version of the run, and a run that another request has locked. Only the log knows the difference. Each of them asks Redis the same number of times, so the time of the answer does not show it either, apart from the fraction of a millisecond in which Guardian checks the run. Redis has an HMAC of each value, so whoever can read Redis cannot try out values.

**Somebody who guesses reaches nothing, as long as the application does its part.** When the value is right and it is the turn of the stage, Guardian has to let the request through, because it cannot know who sent it. So:

- **Check the signature of the caller before Guardian,** in Spring Security or in a filter with an earlier order. Then a guess never gets as far as a lookup. If the handler checks it instead, nothing happens to the run, because an answer from 400 on does not count. But the different answer tells that the value exists.
- Use values that nobody can guess, as the IDs of payment providers are.

**A lookup never gives anybody a cookie.** A webhook would receive the run of the user. This also applies when a browser sends the request, because Guardian cannot tell a browser of the user from any other. The browser of the user does not need a new cookie: it refers to the run in Redis, and always means its current state. After the last stage the cookie refers to nothing, which is the same as no cookie.

A stage with a lookup that stores the run with `CLIENT` contradicts this, because the run would have to go to whoever sent the request. A version with such a stage cannot be used, and the log says what to change. **Rejected:** keep the run in Redis all the same. Nobody could see in the console where the run really is.

**A request that finds nothing writes nothing.** The search is a script that only reads. A lock is taken only on a run that was found, and ends with the answer when the request is refused.

**The cookie comes first.** `COOKIE_OR_IDENTIFIER` uses a lookup only when the browser sent no cookie of the flow. A cookie that is expired or unreadable is not replaced by a lookup. `IDENTIFIER_ONLY` never uses the cookie.

**How the index works**

- The key is `guardian:{environment}:{audience}:index:{hash}`. The hash is an HMAC of the version, the name of the group and the values with their types. The entry is a sorted set of run IDs with their expiry.
- It is written by the same script that saves the run, so the two never differ. The script also removes the values of the stage before.
- The entry is only a hint. After the run is locked, Guardian calculates its values again and compares them. A run that moved on in between does not count as found.
- The values are not stored with the run. They follow from its context and its version, and neither changes.
- An expression returns up to 10 groups with at least one value each. An empty text is an error, because many runs could have it.
- When a lookup fails in one stage, the other stages and versions still look. All of them have to find the same run.
- When Redis is not available, the answer is 503, whatever the value is.

**The documentation has to say:** a webhook can be faster than the response of the stage that binds the value. It finds nothing then and gets 409. Payment providers send it again.

## Operation

### 31. Metrics

**Micrometer stays optional.** The starter does not bring it along. It counts when the application has one `MeterRegistry`, as every application with the actuator does. Only the package `internal.metrics` knows Micrometer.

[Metrics, health and logs](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/metrics-and-logs.md) lists the metrics. These choices are behind them:

- **Names begin with `guardian_`,** as those of guardian-server do, and results are words such as `succeeded` and `failed`.
- **Labels only have values from a limited set:** the name and ID of a flow, the name of a stage, the number of a version, and fixed words. The name is there for people, and the ID because two flows can have the same name. The key of a stage is left out: it is a UUID that tells people nothing, and no two stages of a version have the same name.
- **`guardian_requests_total` counts what each flow says.** A request that belongs to two flows counts twice. When the first allows it and the second blocks it, both are right about their flow. A flow that leaves the request to another one says nothing ([decision 10](#10-one-request-several-flows)), as in the log.
- **`version` is the version whose rules decided,** so that people see the traffic of each version, and whether a new one blocks more than the one before. It is the one of the run, or the one for new runs when the request has no run that it can continue. A run of an older version that does not know the stage counts as none here, because only the new version protects this request. The log names no version then, because it only names the one of the run. Without any version, the label is `unknown`, as for a stage: all series of a metric need the same labels, and a guess would be wrong just while something is broken.
- **Series go away with their version.** After every change of the configuration, Guardian removes the counters of versions, flows and names that it no longer has. Otherwise every publication would leave series behind until the application restarts. While older versions are being loaded, their numbers are not known, so nothing of that flow is removed.
- **The reason is the real one, also for a lookup.** The client never sees it, see [decision 30](#30-lookups).
- **`CONTEXT_ONLY` is `not_checked`.** "Allowed" would claim that somebody looked.
- **`guardian_overhead_seconds` has the steps before and after the handler separately.** They run at different times and sometimes in different threads. Waiting for the client to send the body is left out, because the application would wait for it too. Waiting for Redis is part of it.
- **The age of the configuration is infinite when there is none,** so that an alert for an old configuration also covers a missing one.
- **`guardian_redis_paused` stays 1 until a request gets an answer from Redis again.** Between the attempts, Guardian does not know whether Redis is back.

**A metric never harms a request.** An error of Micrometer is logged, and the request goes on.

**Requests that passed unchecked because of a defect have the flow `unknown`.** A new metric would be one more to know, and this one already says what happened to requests. Their series does not go away with a version.

**Rejected:** observations or traces for each check. They cost more than the check itself.

### 32. Health

**Guardian never reports `DOWN` or `OUT_OF_SERVICE`.** Many load balancers and platforms take an instance away when `/actuator/health` says so. Nothing would get better by that: all instances share the same guardian-server and Redis, so all of them would go at once. And most requests still work, because only stages with `SERVER` need Redis, and the last flows stay in use without guardian-server.

| Status | When |
|---|---|
| `UP` | The flows are up to date, all versions can be used, and Redis is there if it is configured or needed |
| `UNKNOWN` | Anything of this is not true. The details say what |

`UNKNOWN` is answered with 200, and any other part of the application that is `UP` outweighs it. Whoever wants an alarm uses the metrics.

- The details have the state of the configuration and of Redis, and the names of flows. They have no address, because it could contain a password or show the inside of a network.
- The check only reads what Guardian knows already. It never waits for Redis or guardian-server.
- Guardian does not add itself to the readiness group.

**Rejected:** a status of its own, such as `DEGRADED`. Tools do not know it, and an application can have rules for the statuses that it knows.

### 33. Telling the application about refused requests

An application can declare beans of `FlowRefusalListener`, in the same way as a `BlockedRequestHandler`. Each hears about every refused request, also in `MONITOR`.

- **One thread in the background calls them.** The request never waits, and an exception is only logged.
- **Up to 1,000 refusals wait.** When a listener is slower than that, more are dropped, counted in `guardian_refusals_dropped_total` and logged once a minute at most. Without a limit, a slow listener would fill the memory.
- **What it hears:** flow, stage, reason, time, and whether the request was blocked. It hears nothing of the request itself, because its values are private and the request may be over.
- **The reason must not go to the client.** For a lookup it would tell that a guessed value exists.
- When the application stops, refusals that still wait are dropped.

**Rejected:** events of Spring. By default, a listener of an event runs in the thread that publishes it, and an application can change this for all of its events. The thread and the limit would then depend on settings that have nothing to do with Guardian.

### 34. Many requests with the same problem in the log

A flow in `MONITOR` can refuse every request, for example when its first stage is missing. One line for each would fill the disk.

For the same flow, stage and reason, the log has the first 5 requests of a minute in full, and then one line that says how many more there were. A new reason is always seen at once, however many others there are. The metrics have the exact numbers.

This also applies in `ENFORCE`, where somebody could send blocked requests on purpose.

**Changed:** the same limit holds for every other warning and error that a request can cause, such as a response check that fails, a value that does not fit, a run that cannot be saved, or a defect in Guardian.

- What counts as the same problem never contains anything that a client can choose, or a number that is different every time. Otherwise every request would be a new problem.
- The line names the version of the run, because its rules decided and not those of the published version. The version does not count for the limit, so many old runs with the same problem are still one problem.
- After 1,000 different problems in a minute, all others count as one. No application has so many, so this only limits the harm of a mistake in the rule above.
- Only the first line of a defect has the stack trace. The others name the exception and the line where it happened.

**Rejected:** a sample, such as every hundredth request. A rare problem would then be missing.

### 35. Tests without guardian-server

**Agreed:** a module of its own, `guardian-spring-boot-starter-test`, which applications only add for their tests. It gives the real filter flows from a file, keys of its own and a Redis in memory. Everything else is the code that also runs in production.

**It cannot get into production by accident.** Only the test framework of Spring reads its entry in `spring.factories`, so the module does nothing in a real application, even when it is on the classpath. The starter knows nothing about it: no property, profile or bean of an application can make it take flows from a file or use known keys. The keys are random in every application context, so a cookie from a test is worthless everywhere else.

**Rejected:** a property such as `guardian.mode=test`. Somebody copies it, or sets it through an environment variable, and nothing is protected any more.

**Without `@GuardianFlows`,** the application has no flows, and all requests pass. So tests that existed before Guardian go on working with only the dependency. The module replaces the server, the credential, the keys and the address of Redis, also when the application configures them. All other properties count as they are.

**Flows come from a file** that has the form of a published version, so that the server can export it and a pull request shows what changed. [The flow file](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/flow-file.md) describes it.

- Nobody has checked a file that was written by hand. So the test does not start when anything is wrong: an unknown field, a rule that the server checks for the graph, an expression that does not compile, or no stage of this service. In production, a broken version only affects its flow, but a test that silently checks nothing is worse than one that fails.
- The server checks more, such as names in expressions. A file that works in tests can still be refused when somebody publishes the flow.
- **The warnings of the server are left out,** such as the one about an earliest time without effect. The test only refuses a file or accepts it. guardian-server shows the warnings to whoever changes the flow. Some cases of `flow-check-examples.json` have a list of them, which the tests of this module ignore.
- Flows are always enforced. The mode belongs to an environment and not to a version.
- All files of a test are of one project, because a file does not know its project. So flows with `sharesRequests` share their requests there.

**Rejected:** flows in Java code. They would be a second way to describe the same thing, and nobody could compare them with what is published.

**`SERVER` storage runs the real Lua scripts in memory,** with the library LuaJ. A second implementation of the rules in Java would be wrong sooner or later. LuaJ comes only with this module, so no real application has it. The shared examples in `flow-examples.json` run through this module, those with `SERVER` storage also against a real Redis, and the results are the same. This leaves out four examples, which only `FlowExamplesTest` of the starter covers. Three have a flow that the server would not publish, so this module refuses their files. In the fourth, the client sends a cookie that a browser has already thrown away.

**A test user has one cookie that never changes.** A filter before the one of Guardian exchanges it for the cookies that a browser would have by then, and keeps those of the response. So a test does not have to carry cookies from one response to the next request, and works the same with `MockMvc` and with a real port.

**Time:** a test lets time pass for one user, which makes everything that is stored for their run older. A clock that a test moves for the whole application would end the runs of all other tests that share the application context, so they could not run in parallel.

**A run placed with `after` belongs to nobody,** as if the user had signed in later. The first stage with a user takes it, see [decision 23](#23-who-a-run-belongs-to). A value that the stage would not keep is refused, because the real run could not have it.

### 36. Publication

**Agreed:** the SDK is published to Maven Central, in two steps that only the owner can do: push a tag, and publish the checked bundle on the page of Maven Central. The workflow can never publish on its own, because a version on Maven Central cannot be taken back. [releasing.md](releasing.md) has the steps.

- **The tag starts everything,** as in the other repositories of Guardian. Nobody has to approve the upload, because it waits at Maven Central for the owner anyway.
- **A candidate such as `v1.0.0-rc.1` never gets to Maven Central,** where it would stay forever. The workflow only creates its bundle, which is a folder that Gradle and Maven can use as a repository. It uses no secret.
- **The signing key has a folder of its own,** `~/.gnupg-guardian`, and only one address. A key shows every address that was ever added to it, and nobody can remove it from the key servers. A script creates the key and gives it to GitHub, so that no secret gets onto the screen or into a list of processes. When the key ends, the script extends it, so old signatures stay good.
- **The group is `io.github.prottay-ray`,** the namespace that Maven Central gives to the GitHub name `Prottay-Ray`. Java does not allow a hyphen in the name of a package, so the packages begin with `io.github.prottayray`.
- **The tests and the build run in jobs without secrets.** They use no cache, because another workflow could have put something into it.
- **No plugin of the build sees the key.** The job that has the key and the token runs no Gradle, only two short scripts: one signs with `gpg`, the other uploads with `curl`. A plugin that somebody took over could still change the files before they are signed, but it cannot steal the key and sign something later.
- **Everybody can check that the workflow built a file.** The signature only says that the owner's key signed it. So a job of its own, without any other secret, publishes a proof for each file with `actions/attest-build-provenance`, also for a candidate. `gh attestation verify` compares a file from Maven Central with it. This works because signing and uploading do not change a file, and `test-release.sh` checks that for signing. The proof comes after all checks and before the upload, so there is no upload without it.
- **One plugin is new: CycloneDX.** It writes the SBOM, the list of all libraries, including those inside the jar of `guardian-core`, which no other file names. It runs only in the build, and nothing of it gets into the SDK. It brings about 50 libraries into the build, so their versions are locked, and checked for known vulnerabilities like all others.
- `./gradlew centralBundle` creates the same files on any computer, so the whole way up to the upload can be tried without publishing.

**Rejected:**

- Publishing at Maven Central with every tag, without somebody who looks at the files. A tag is quickly created by mistake.
- A file with the checksums of all libraries of the build (`verification-metadata.xml`). It would notice when a repository delivers another file for the same version. But every update of a library would need a change by hand, also those of Dependabot, and whoever writes the checksums takes them from the same repository. Maven Central does not change a version, the lock files fix all versions, and the scan looks for known vulnerabilities. A plugin that was taken over with a new version would pass this check too.

### 37. What stays the same in 1.x

**Agreed:** an application that works with 1.0 also works with every later 1.x, without a change to its code, its properties or its dashboards. This covers:

| Part | Where it is written down |
|---|---|
| Public classes and methods | `api/*.api` in each module |
| Properties, their types and defaults | `guardian-spring-boot-starter/api/properties.txt` |
| Status and `code` of blocked requests | [Decision 12](#12-responses-to-blocked-requests) |
| Names and labels of the metrics, and the health | [Metrics, health and logs](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/metrics-and-logs.md) |
| The flow file | [The flow file](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/flow-file.md) |

A test fails when one of the first two changes, so nobody changes them by accident. Runs in cookies and in Redis, and saved flows, also stay readable: during a rollout, instances with both versions serve the same users.

**These things can change in every version:** everything in a package called `internal`, all of `guardian-core`, names of beans, texts in the log and in exceptions, and the form of cookies and keys in Redis, as long as the versions understand each other.

**New values are not a break.** A later version can add a `BlockedReason`, a `RefusalReason`, a label value or a property. So a `switch` over the reasons needs a `default`, and a dashboard should not list all of them.

What was changed for this before 1.0:

- `FlowRefusal` and `RunAssert` are interfaces, like `FlowContext` and `FlowRun`. A record or a class with a public constructor could not get another value without breaking somebody.
- The auto-configuration is not public. `guardian.enabled=false` switches Guardian off, so nobody has to name the class.
- The jars have fixed names for Java modules, `io.github.prottayray.guardian.core`, `.spring` and `.spring.test`. Without them, the name would come from the name of the file, and could not be corrected later.

**Kept, although an application could do without it:** `BlockedReason.status()`, because a handler can be called where the status is not set yet, such as in its own test. And all properties for limits and times, because a wrong value could otherwise not be corrected without a new version of the SDK.

### 38. Other stores

Server-side storage means Redis today. Another store may follow, and client-side storage may not always be a cookie.

**Agreed:**

- The rules of a flow, in the package `run`, know only `RunStore`, `RunLock` and `RunSource`. The Javadoc of the first two says everything that a store has to guarantee: one request at a time, one winner, older states that stay worthless, ends, and lookups. `ArchitectureTest` fails when the rules get to know Redis or cookies.
- `RunStoreContract` tests these guarantees without knowing Redis. Another store extends this class, says how to reach it, and has to pass everything.
- **The interface stays internal.** An extension point that nobody uses is only a promise that is hard to keep.
- `guardian.redis.*` stays as it is. Another store would get its own group of properties beside it.

**Not separated:** the package `request` passes cookies on to the filter, and measures whether a run fits into one. An interface between them with a single implementation would only be a guess at what the second one needs.

### 39. What an instance reports

A matcher with a wrong path never fails. The flow only never starts, or stops before this stage, and nobody notices. Only the application knows its handlers.

**Agreed:** every instance sends guardian-server a report, `POST /sdk/v1/instance-state`, for the console:

| Part | Meaning |
|---|---|
| The server-side storage | Its type, when it is configured, also while it is down. The server knows which stages need one |
| Every version that a run can still have | Whether this instance can use it, and why not. Then also whether an older version goes on, so that the console can tell "still protected" from "answers 503" |
| `monitoredByService` for each version | Whether this application only monitors the flow ([decision 40](#40-flows-that-an-application-only-monitors)), whatever its mode is |
| The published and the waiting version of a setting that cannot be read | The problem `SETTING_UNREADABLE` ([decision 4](#a-setting-that-cannot-be-read)). Without a last setting, `usesOlderVersion` is left out, because the requests pass and are not refused |
| Stages without a handler | Stages of this service that certainly fit no handler. The log has a warning too |
| Stages with requests | Those whose matcher was true since the last report, also for blocked requests and in every mode |

**The order counts,** because a report has room for 200 versions: first those that wait, because they start when every instance has reported them, then the published ones, those before them, and the older ones, the newest first. **Changed:** before, only the versions for new runs were in it. With the others, somebody can go back to an older version at once. Stages without a handler and with requests are only in it for the published and the waiting version.

**When:** after a refresh that changed something of the first three, also after the first request of a stage or of its new matcher, and otherwise every 5 minutes.

**The first request of a stage shows within about 30 seconds.** Before, it waited for the usual report. Somebody who had just tried a new flow then read "No request yet" for up to 5 minutes, and thought that something was broken. Now it goes out after the next refresh, which is at most one `guardian.configuration.refresh-interval` away. These rules keep the number of reports small:

- There is never more than one report for each refresh.
- Only the first request since the instance started counts. Later ones of the same stage wait for the usual report. So an instance sends at most one report more for each of its stages and their matchers.
- The instance remembers stages by flow and matcher and not by version, as guardian-server does. After a new version, stages that it has already reported are no reason for a report. Otherwise all instances of a big installation would send another one.
- **Changed: a stage with a new matcher counts as never reported.** guardian-server forgets its last request then, because requests that fit the old matcher say nothing about the new one. Before, the first request that fits the new one could take 5 minutes to show. The instance forgets a matcher when no version has it any more, so what it remembers stays small.
- A stage in a report that the server did not understand counts as reported.
- When 3 reports in a row do not arrive, the next one waits for 5 minutes, whatever its reason is.

**Nothing waits for it.** The thread that refreshes the flows sends it after the refresh, so a slow answer can at most delay the next refresh by `guardian.configuration.request-timeout`. A request only leaves a mark on the matcher. When a report does not arrive, the stages with requests stay for the next one, and the log says so once, but not when guardian-server was only too busy for the first report ([decision 3](#3-startup-without-a-configuration)). A report that the server does not understand is not sent again. It contains IDs only, and nothing of a request or a user.

**A false alarm is worse than silence.** So a stage only counts as one without a handler when all of this is true:

- No handler of Spring MVC, and no servlet or filter with a path of its own, fits its matcher. Everything in the matcher that is not a comparison of the method or the path could be true. Upper and lower case, slashes, endings such as `.json` and regular expressions in the pattern of a handler are no reason.
- The application has started, and the last refresh came to the same result. An application can register handlers later.
- No request has done the stage since the start. Then something answers it.

The report says nothing about handlers when the application has functional endpoints, a `HandlerMapping` of its own, one that Spring has not created yet, several `DispatcherServlet`s, another servlet or a framework such as Jersey for all paths, a filter that changes the method or the path (`HiddenHttpMethodFilter`, UrlRewriteFilter), or no Spring MVC. Stages with `GET` are mostly not reported either, because Spring Boot answers files below `/**`.

**What stays possible:** a filter of the application for all paths that answers some of them itself, or sends them to another path. Nobody can see this from outside. The stage is reported until a request has done it.

**Rejected:** asking Spring for the handler of an example request. It would run code of the application, such as conditions of its own, and nobody knows an example that fulfils the matcher.

### 40. Flows that an application only monitors

A flow can have stages in services of several teams, and only the managers of its project can change its mode. When it blocks requests of a service that it should not, whoever is on call for this service may reach nobody. Until now, only `guardian.enabled=false` helped, which switches off all flows and the context in them.

**Agreed:** `guardian.monitored-flows=12,15` lets this application only monitor the flows with these IDs, after a restart.

- **It never makes anything stricter.** `ENFORCE` counts as `MONITOR`. `MONITOR`, `CONTEXT_ONLY` and a flow that is switched off stay as they are.
- **It is the real `MONITOR`** ([decision 8](#8-monitor-and-context-only-modes)). Problems are reported as `would_block`, runs move on, and one that breaks a rule gets the mark. When the property is removed, `ENFORCE` blocks these runs with `before_enforce`.
- **Only this application changes.** Other services of the flow go on enforcing it. They also block runs that broke a rule here, because they see the mark. When a whole flow has to stop blocking, set the property in all of its services, or change the mode in the console.
- **The ID and not the name,** because a name can change, and two flows can have the same one. Every message about a refused request has it after the name of the flow.
- **Nobody should forget it.** There is a warning at every start with the names of the flows, `monitoredFlows` in the health, and every instance tells guardian-server, so that the console can warn the owners of the flow. The health stays `UP`, because somebody wants it like this.
- **An ID that does not exist is a warning,** not an error, because a typing mistake at night must not keep the application down. The warning says which flows there are.

`guardian-spring-boot-starter-test` ignores the property. Its flows come from files with IDs of their own, and a test checks what a flow says, also while an application only monitors it.

**Rejected:** a change without a restart, for example through an actuator endpoint. It would be a second way to switch off protection, and it would have to be secured, and each instance would have to be told. **Rejected:** a list of flows to switch off completely. `MONITOR` blocks nothing either, and keeps the context that the application needs.

### 41. Switching Guardian off

Whoever decides about Guardian asks first how to get rid of it when it causes trouble.

**Agreed:** `guardian.enabled=false` stops everything that Guardian does in an application, after a restart. Only an empty `FlowContext` stays, so that code which uses it still starts.

- **The value is read like every Boolean in Spring.** At first, everything except `false` left Guardian on. With `off`, it went on blocking, and nothing said so.
- **Any other value stops the start,** also an empty one. This is stricter than for an unknown ID in `guardian.monitored-flows`, because nobody can guess what `flase` should do: Guardian would go on although somebody wanted it off, or nobody would check anything because of a typing mistake.
- **No other property is read,** because a wrong one can be the reason for switching it off.
- **There is a warning at every start,** because nothing else shows it: an application without Guardian has no metrics, no health and no report to guardian-server.
- **Only this application changes.** Its stages no longer move runs on, so other services of the flow block its users. Guardian cannot prevent this, because nobody can tell such a user from one who skipped the stage.

- **In a native image, a warning says that Guardian is still on** when the property is `false` only at the start. Spring chooses the beans when the image is built, so the property comes too late. Somebody in an emergency must not believe that it worked. The start does not fail, because an application that is down is worse than one with Guardian.

An application without a web server never checks requests, so it ignores the property.

**Rejected:** a change without a restart, for the reasons in [decision 40](#40-flows-that-an-application-only-monitors).

## Changes needed on the server

| From | Change | State |
|---|---|---|
| 5 | Start a version when all connected instances have it, see below | Done |
| 6 | Reject `request.route`. Reject a path that is compared with a text ending in `/`, and a method compared with `HEAD` | Done |
| 7 | Warn about a matcher that tests neither the method nor the path | Done |
| 8 | Reject lookups, index parameters and uses of `context` when context propagation is off | Done |
| 14, 27 | Warn about a stage that finds its run with a lookup and stores it with `CLIENT`: a webhook would receive the cookie, and the user loses the run | Done, [decision 30](#30-lookups) asks for more |
| 24 | Reject a TTL above 24 hours on a stage with `CLIENT` | Done |
| 27 | Warn when a `CLIENT` stage leads to several stages and at least one of them uses `SERVER`: an old cookie can take the other branch too | Done |
| 4 | Deliver settings and versions separately, and only versions that runs can still have | Done |
| | Rename `contextStoragePolicy` to `storagePolicy` | Done |
| 28 | Reject a pattern of `matches()` that is not a text in the expression itself, so that the console shows the problem and not only the log of the application | Done |
| 30 | Reject a stage that finds its run with a lookup and stores it with `CLIENT`, instead of only warning about it. The SDK cannot use such a version | Requested |

### The start of a version

`publishedVersionId`, `nextVersionId` and `previousVersionId` in the answer of `GET /sdk/v1/flows` say what new runs use, as [decision 5](#5-new-versions-across-services) describes. They are part of `snapshotId`, which only changes when one of them or anything else in the settings changes. `deliveredAt` is not part of it, because it changes with every answer.

A version starts when every connected instance of every service with a stage in it did both of these. An instance is connected for 90 seconds after its last request.

1. It sent an `If-None-Match` with the `snapshotId` of an answer that has the version. The SDK only does this when it has loaded all versions.
2. It reported the version without a problem.
