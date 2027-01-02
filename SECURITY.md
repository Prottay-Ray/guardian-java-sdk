# Security

## Reporting a vulnerability

Please report vulnerabilities privately, not in a public issue. Open the **Security** tab of this repository on GitHub and choose **Report a vulnerability**.

Describe what an attacker can do, the version, and the steps to reproduce it. Leave out real secrets and personal data.

We aim to answer within 5 working days. When the report is confirmed, we agree with you on a date to publish the fix and the advisory, and name you in it if you like.

## Supported versions

| Version | Security fixes |
|---|---|
| Newest minor version of the newest major version | Yes |
| Everything older | No, please update |

The SDK has not been released yet. Until 1.0.0, only the newest commit on `main` gets fixes.

## What to know when using the SDK

[What holds against an attacker](https://github.com/Prottay-Ray/guardian/blob/main/docs/concepts/security.md) lists what we tried, and what the application has to do itself.

- **Libraries inside the jar:** `guardian-core` contains CEL and the libraries it needs, under other package names. Scanners may not see them. `META-INF/THIRD-PARTY-NOTICES.txt` lists them, we check them every week, and a vulnerability in one of them is handled like one in Guardian itself.
- **Spring Boot 3.5** no longer gets free updates, and has known vulnerabilities that are only fixed in Spring Boot 4 or with commercial support. The SDK works with 3.5 and does not bring it along, but we recommend Spring Boot 4. When you add Lettuce to an application with Spring Boot 3.5, also set newer versions of what it brings along: `netty.version=4.1.137.Final` and `io.projectreactor:reactor-core:3.8.7`. We test with these.
- **Keep the keys secret.** Whoever has `guardian.keys` can read and forge every run of that environment. Use another key in each environment.
- **A stolen cookie works for everybody,** unless runs belong to their users. [This turns it on](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/users.md).
- **An old cookie can be sent again.** With `CLIENT` storage, a stage can therefore be repeated until the run expires, but never skipped. Payments and codes need protection against repetition in the application.
- **Use HTTPS** for `guardian.server-url`. Requests are signed, but answers are not, so without encryption someone in the network could change the flows.
