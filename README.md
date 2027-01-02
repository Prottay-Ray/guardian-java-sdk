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

**A library for Spring Boot services that checks each request against what really happened before it: which steps succeeded, when, and with which values. It also carries context from one request to the next, across services.** For example, a payment has to come after its booking and has to be exactly its price, and the code for the payment gets the booking ID.

It needs Java 17 or later, and Spring Boot 3.5 or 4 with Spring MVC.

## Use it

Add the starter with Gradle:

```kotlin
implementation("io.github.prottay-ray:guardian-spring-boot-starter:1.0.0")
```

Or with Maven:

```xml
<dependency>
    <groupId>io.github.prottay-ray</groupId>
    <artifactId>guardian-spring-boot-starter</artifactId>
    <version>1.0.0</version>
</dependency>
```

**1.0.0 comes to Maven Central with its release.** Until then, [try the release candidate](docs/releasing.md#trying-a-candidate).

[Protect your first service](https://github.com/Prottay-Ray/guardian/blob/main/docs/start/first-service.md) then connects your application to Guardian and builds a flow, in about ten minutes. Your code only has to know Guardian when it stores a value for a later request, or uses one. For that, Spring injects the `FlowContext`:

```java
// In booking-service, while it handles POST /bookings
flowContext.put("bookingId", booking.id());

// In payment-service, while it handles POST /payments
long bookingId = flowContext.get("bookingId", Long.class).orElseThrow();
```

The two services need no shared table for this, and no call to each other. The user cannot read or change the values. [Context propagation](https://github.com/Prottay-Ray/guardian/blob/main/docs/concepts/context.md) explains how it works and what it is for.

## How it works

People draw the flow once in [guardian-console](https://github.com/Prottay-Ray/guardian-console), and [guardian-server](https://github.com/Prottay-Ray/guardian-server) stores it. The SDK loads it in the background and enforces it inside your service:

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

## Documentation

All documentation for users is in the repository [guardian](https://github.com/Prottay-Ray/guardian):

- **Start:** [protect your first service](https://github.com/Prottay-Ray/guardian/blob/main/docs/start/first-service.md), or [let your coding agent do it](https://github.com/Prottay-Ray/guardian/blob/main/docs/agents/set-up.md)
- **Write code:** [pass values on](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/context.md), [test your application](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/testing.md), and [everything else about the SDK](https://github.com/Prottay-Ray/guardian/tree/main/docs/java-sdk)
- **Run it:** [properties](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/sdk-properties.md), [switch Guardian off](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/switch-off.md), and [when something goes wrong](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/troubleshooting.md)

## Work on it

You need Java 17, and Docker for the tests with a real Redis. Gradle downloads the newer Java that one check needs.

```bash
./gradlew test boot4Test   # the tests, with Spring Boot 3.5 and 4
./gradlew spotlessApply    # fix the formatting
./gradlew build            # all checks and tests
```

- [CONTRIBUTING.md](CONTRIBUTING.md) explains the structure, the checks and the conventions
- [The decisions](docs/decisions.md) say why the SDK works as it does, and [Releasing](docs/releasing.md) how a version is published
- [SECURITY.md](SECURITY.md) says how to report a vulnerability
- [Apache License 2.0](LICENSE)
