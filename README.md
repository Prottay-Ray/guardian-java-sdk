# guardian-java-sdk

A library for Spring Boot services that makes sure requests arrive in the right order, such as *create booking → pay → confirm*. It also carries values, such as a booking ID, from one request to the next.

[![CI](https://github.com/Prottay-Ray/guardian-java-sdk/actions/workflows/ci.yml/badge.svg)](https://github.com/Prottay-Ray/guardian-java-sdk/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
[![Java 17 or later](https://img.shields.io/badge/Java-17%2B-blue)](#versions-and-status)

```mermaid
sequenceDiagram
    participant Client
    box Your service
        participant Guardian as Guardian SDK
        participant Code as Your controller
    end
    Client->>Guardian: POST /payments
    Guardian-->>Client: 409, there is no booking yet
    Client->>Guardian: POST /bookings
    Guardian->>Code: allowed
    Code-->>Guardian: stores the booking ID
    Guardian-->>Client: 200, and an encrypted cookie
    Client->>Guardian: POST /payments, with the cookie
    Guardian->>Code: allowed, and the booking ID is there
    Code-->>Client: 200
```

You draw the flow once in [guardian-console](https://github.com/Prottay-Ray/guardian-console), and [guardian-server](https://github.com/Prottay-Ray/guardian-server) stores it. The SDK loads it in the background and enforces it inside your service.

## What it does

- **Keeps the order.** Each request of a flow is checked before your code runs: its place, its time limits, how often it may come, and your own conditions
- **Carries values.** What one request stores, a later one can read, also in another service. The user cannot read or change it
- **Works without a database.** The state of a user in a flow, the **run**, is encrypted in a cookie. Use your own Redis for steps that must count exactly once
- **Never waits for guardian-server.** No request does, because the flows are already in your service
- **Can only watch at first.** A new flow can log what it would block, and block nothing
- **Is easy to test.** Your tests need no guardian-server, no keys and no Redis

## Quick start

You need an application with Spring MVC, and a guardian-server. [This guide](https://github.com/Prottay-Ray/guardian/blob/main/docs/quickstart.md) starts one on your computer, and [this one](https://github.com/Prottay-Ray/guardian/blob/main/docs/connect-a-service.md) goes from an empty application to a blocked request in ten minutes.

**1. Install the SDK.** It is not published yet, so install it into your local Maven repository first. Run this in a copy of this repository:

```bash
./gradlew publishToMavenLocal
```

**2. Add the starter.** With Gradle, `mavenLocal()` also has to be in your `repositories`:

```kotlin
implementation("io.github.prottay-ray:guardian-spring-boot-starter:1.0.0-SNAPSHOT")
```

With Maven:

```xml
<dependency>
    <groupId>io.github.prottay-ray</groupId>
    <artifactId>guardian-spring-boot-starter</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

It is the only dependency you need, unless a flow uses [server-side storage](docs/redis.md#choose-who-keeps-a-run).

**3. Connect your application.** In the console, create a service with the name of your application and a credential for the environment. Then set:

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

**All services of a flow need the same key, and every environment needs its own.** The log shows a fingerprint of it at startup, so you can compare services. [This is how you replace it](docs/operation.md#replace-the-key).

Nothing else is needed: Guardian now checks every request that is a stage of a flow. Start a new flow in the mode `MONITOR`, which the console calls "Monitor". It blocks nothing, and the log says what it would block.

## Use a value from an earlier request

Two methods of a controller. `flowContext` is a `FlowContext`, which Spring injects like every other bean:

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

[Pass values on](docs/context.md) has the complete class and all rules.

A client that pays without a booking never reaches your code. It gets the status 409 and this answer:

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "This step has no beginning, took too long, or is already done. Check that before you start again.",
  "code": "FLOW_RUN_NOT_FOUND"
}
```

[You can answer in another way](docs/blocked-requests.md), for example with a redirect.

## Documents

| I want to | Read |
|---|---|
| Pass values from one request to the next | [Pass values on](docs/context.md) |
| Know the codes of blocked requests, or answer them myself | [Answer blocked requests](docs/blocked-requests.md) |
| Test an application that uses Guardian | [Test your application](docs/testing.md), and [the flow file](docs/flow-file.md) |
| Use a flow in several services, or a request in several flows | [Several services in one flow](docs/several-services.md) |
| Choose between a cookie and Redis, count a stage exactly once, or connect a webhook | [Server-side storage](docs/redis.md) |
| Protect runs of users who sign in, so that a stolen cookie does not work for somebody else | [Let a run belong to its user](docs/users.md) |
| Know what to consider in my application, or use Spring Security, a proxy, CORS, virtual threads or a native image | [Applications of every kind](docs/applications.md) |
| Look up a property | [Properties](docs/properties.md) |
| See metrics, health and costs, or enforce a flow that was only monitored | [Run Guardian in production](docs/operation.md) |
| Find out what happens when something fails | [When something goes wrong](docs/troubleshooting.md) |
| Know how it works inside | [How Guardian works](docs/how-it-works.md) and [the decisions](docs/decisions.md) |

## Versions and status

> **Status, 25 December 2026:** everything described here works, but the SDK is not released yet.

| | Works with |
|---|---|
| Java | 17 or later |
| Spring Boot | 3.5 or 4, as a Servlet application. We recommend Spring Boot 4, because 3.5 [no longer gets free security updates](SECURITY.md) |
| guardian-server | The same version as the SDK, or a newer one |
| Redis | 6.2 or later, only for [server-side storage](docs/redis.md) |

**Not in version 1:** WebFlux (an application that uses it does not start with Guardian, and says why), stages that are not HTTP requests, parallel branches that wait for each other, Redis Cluster, several cookies, API keys, and a guarantee that business logic runs exactly once.

## Part of Guardian

| Repository | What it does |
|---|---|
| [guardian](https://github.com/Prottay-Ray/guardian) | Start here: documentation, deployment and examples |
| [guardian-server](https://github.com/Prottay-Ray/guardian-server) | Stores flows, people and credentials, and delivers flows to your services |
| [guardian-console](https://github.com/Prottay-Ray/guardian-console) | The web console where people build and publish flows |
| [guardian-java-sdk](https://github.com/Prottay-Ray/guardian-java-sdk) | Runs in your Spring Boot services and enforces the flows |

## Contributing, security and license

- [CONTRIBUTING.md](CONTRIBUTING.md) explains the structure, the checks and the conventions, and [CHANGELOG.md](CHANGELOG.md) lists what changed
- [SECURITY.md](SECURITY.md) says how to report a vulnerability
- [Apache License 2.0](LICENSE)
