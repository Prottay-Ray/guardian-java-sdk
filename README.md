<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/banner-dark.svg">
    <img src="docs/images/banner-light.svg" alt="Guardian Java SDK. The booking costs 450. A payment of 450 reaches your code, which also gets the booking ID. A payment of 45 is blocked.">
  </picture>
</h1>

<p align="center">
  <a href="https://github.com/Prottay-Ray/guardian-java-sdk/actions/workflows/ci.yml"><img src="https://github.com/Prottay-Ray/guardian-java-sdk/actions/workflows/ci.yml/badge.svg?branch=main" alt="State of CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache_2.0-2457d6" alt="License: Apache 2.0"></a>
  <img src="https://img.shields.io/badge/Java-17%2B-0b7a66" alt="Needs Java 17 or later">
  <img src="https://img.shields.io/badge/Spring_Boot-3.5_%7C_4-0b7a66" alt="Works with Spring Boot 3.5 and 4">
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="docs/context.md">Pass values on</a> ·
  <a href="docs/testing.md">Test your application</a> ·
  <a href="docs/properties.md">Properties</a> ·
  <a href="docs/operation.md">Production</a> ·
  <a href="#switch-it-off">Switch it off</a> ·
  <a href="docs/troubleshooting.md">When something goes wrong</a>
</p>

**A library for Spring Boot services that checks each request against what really happened before it: which steps succeeded, when, and with which values.** For example, a payment has to come after its booking and has to be exactly its price.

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
    Code-->>Guardian: stores the booking ID and the price, 450
    Guardian-->>Client: 200, and an encrypted cookie
    Client->>Guardian: POST /payments, amount 45
    Guardian-->>Client: 409, the amount is not the price
    Client->>Guardian: POST /payments, amount 450
    Guardian->>Code: allowed, and the booking ID is there
    Code-->>Client: 200
```

You draw the flow once in [guardian-console](https://github.com/Prottay-Ray/guardian-console), and [guardian-server](https://github.com/Prottay-Ray/guardian-server) stores it. The SDK loads it in the background and enforces it inside your service.

## What it does

<table>
  <tr>
    <td width="33%" valign="top"><b>Checks order and values</b><br>Before your code runs, Guardian checks the place of a request, its time limits, how often it may come, and its values: <code>request.body.amount == context.price</code></td>
    <td width="33%" valign="top"><b>Carries values</b><br>What one request stores, a later one can read, also in another service. The user cannot read or change it.</td>
    <td width="33%" valign="top"><b>Works without a database</b><br>The state of a user in a flow, the <b>run</b>, is encrypted in a cookie. Use your own Redis for steps that must count exactly once.</td>
  </tr>
  <tr>
    <td valign="top"><b>Never waits for guardian-server</b><br>The flows are already in your service. A check costs <a href="docs/operation.md#what-it-costs">about 0.1 ms, or 1 ms with Redis</a>.</td>
    <td valign="top"><b>Can only watch at first</b><br>A new flow can log what it would block, and block nothing.</td>
    <td valign="top"><b>Is easy to test</b><br>Your tests need no guardian-server, no keys and no Redis.</td>
  </tr>
</table>

## Use a value from an earlier request

Spring injects `flowContext`, a `FlowContext`. The booking service stores two values:

```java
flowContext.put("bookingId", booking.id());
flowContext.put("price", booking.price());
```

Guardian compares the price itself, with the check from above. The service that takes the payment only reads the ID:

```java
long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
```

The values and the step only count when your application answers with success. [Pass values on](docs/context.md) has the complete class and all rules.

A client that pays without a booking gets the status 409 and this answer, or [one of your own](docs/blocked-requests.md):

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "This step has no beginning, took too long, or is already done. Check that before you start again.",
  "code": "FLOW_RUN_NOT_FOUND"
}
```

## Switch it off

**`guardian.enabled=false` stops everything that Guardian does in an application,** after a restart. As an environment variable, it is `GUARDIAN_ENABLED=false`. No request is checked or blocked, there is no connection to guardian-server or Redis, and the other properties do not matter, even when they are wrong. A warning at every start says that Guardian is off.

- **Your code gets no values from earlier requests.** `FlowContext` is still there, but empty, so the `orElseThrow()` above fails. Decide before an emergency what your code does then.
- **Other services go on enforcing their flows, and block users who did a step here.** To stop a whole flow, use the console, or set the property in all of its services.

Often, a gentler way is enough:

| Way | Applies to | How fast | What stays |
|---|---|---|---|
| Change the flow to Monitor in the console | One flow, in all services | Within 30 seconds, no restart | Everything, but nothing is blocked |
| `guardian.monitored-flows=12` | The flows with these IDs, in this application | After a restart | Everything, but these flows block nothing here |
| `guardian.enabled=false` | All flows, in this application | After a restart | Nothing |

In a native image, `guardian.enabled` is fixed when you build it. [Switch Guardian off](docs/operation.md#switch-guardian-off) has the details.

## Quick start

### With your AI agent

Open the folder of your service, and give this to Claude Code, Codex, Cursor or another agent that can run commands there:

```text
Connect the Spring Boot service in this folder to Guardian, which makes sure that requests
arrive in the right order and with the right values:
https://github.com/Prottay-Ray/guardian-java-sdk

1. Check that the service has Java 17 or later, Spring Boot 3.5 or 4, and Spring MVC, not
   WebFlux. If not, say so and stop. Clone the repository next to this folder. Read its
   README.md, and applications.md, context.md, flow-file.md and testing.md in docs. Then read
   docs/connect-a-service.md of https://github.com/Prottay-Ray/guardian.
2. Look at the endpoints and propose one flow: its stages, the time for each, the values that
   later requests need or must match, such as an ID or a price, what it would block, and whether
   it needs a Redis. List the files you want to change. Then stop, ask me, and go on with the
   next steps only after I agree.
3. Add the dependencies and the settings, and the code that keeps the values. Never ask for,
   print or save a secret. Do not stop or change anything that already runs here.
4. Write the flow as a flow file, and tests for the right order, a wrong order, a wrong value
   and the ID of somebody else. They need no Guardian server and no secret. Run all tests of
   the service.
5. Show me the results, and what only I can do: set up the Redis if the flow needs one, create
   the service and its credential in the console, import the flow file there as a new flow, set
   the address of the server, the credential ID and the two secrets as environment variables,
   finalize the flow, and publish it in Monitor, which blocks nothing. Show the line in the log
   that then says what Guardian would block. Say how the service starts until then. Never
   publish, and never switch a flow to Enforce.
```

The tests show that the flow works before you set up anything. The rest takes a few minutes in the console.

### By hand

You need an application with Spring MVC, and a guardian-server. [This guide](https://github.com/Prottay-Ray/guardian/blob/main/docs/quickstart.md) starts one on your computer, and [this one](https://github.com/Prottay-Ray/guardian/blob/main/docs/connect-a-service.md) goes from an empty application to a blocked request in ten minutes.

**1. Install the SDK.** It is not published yet, so install it into your local Maven repository first. Run this in a copy of this repository:

```bash
./gradlew publishToMavenLocal
```

**2. Add the starter.** With Gradle, `mavenLocal()` also has to be in your `repositories`:

```kotlin
implementation("io.github.prottay-ray:guardian-spring-boot-starter:1.0.0-SNAPSHOT")
```

With Maven, which looks into the local repository by itself:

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

Every property can also be an environment variable, such as `GUARDIAN_CREDENTIAL_ID`. The two secrets always belong there:

| Variable | Value |
|---|---|
| `GUARDIAN_CREDENTIAL_SECRET` | The secret of the credential, as the console showed it |
| `GUARDIAN_KEYS_K1` | A key that protects the cookies. Create it with `openssl rand -base64 32` |

**All services of a flow need the same key, and every environment needs its own.** The log shows a fingerprint of it at startup, so you can compare services. [This is how you replace it](docs/operation.md#replace-the-key).

Without guardian-server and these values, the application does not start. To start it before you have them, set the environment variable `GUARDIAN_ENABLED=false`. [Nothing is checked then](#switch-it-off).

Guardian now checks every request that is a stage of a flow. Start a new flow in the mode `MONITOR`: it blocks nothing, and the log says what it would block.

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

> **Status, 28 December 2026:** everything described here works, but the SDK is not released yet.

| | Works with |
|---|---|
| Java | 17 or later |
| Spring Boot | 3.5 or 4, as a Servlet application. We recommend Spring Boot 4, because 3.5 [no longer gets free security updates](SECURITY.md) |
| guardian-server | The same version as the SDK, or a newer one with the same major version |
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
