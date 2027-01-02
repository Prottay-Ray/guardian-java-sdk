# Working on guardian-java-sdk

These rules keep the code easy to read and to change. The build enforces most of them. [docs/decisions.md](docs/decisions.md) says why the SDK works as it does.

**All documentation for users is in `docs/` of the repository [guardian](https://github.com/Prottay-Ray/guardian).** Three of its pages help here too: [how a request is checked](https://github.com/Prottay-Ray/guardian/blob/main/docs/concepts/how-a-request-is-checked.md), [the API of guardian-server for SDKs](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/sdk-api.md), and [the words of Guardian](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/glossary.md).

## Structure

`guardian-core` knows neither Spring nor the Servlet API. Its packages are under `io.github.prottayray.guardian.core.internal`.

| Package | Contains |
|---|---|
| `client` | Signed requests to guardian-server |
| `json` | Reading JSON strictly |
| `log` | Limits how often requests can write the same to the log, and keeps defects away from the application |
| `expression` | Compiling and running CEL expressions |
| `configuration` | The compiled configuration, and its refresh in the background |
| `saved` | The saved configuration: its format, and the copy in a file |
| `run` | The rules of a flow: which stage a request is, and whether it may happen now. It knows neither Redis nor cookies, only the interfaces `RunStore`, `RunLock` and `RunSource` |
| `key` | The keys of the deployment, and those that are derived from them |
| `seal` | Turns runs into encrypted text and back. Only this package knows Nimbus |
| `cookie` | Runs in cookies |
| `redis` | Runs and the saved configuration in Redis: the scripts, locks and the pause after failures. It does not know Lettuce |
| `request` | Everything about one request: checking it, its context, and moving its runs on |
| `state` | What an instance reports to guardian-server about itself |

`guardian-spring-boot-starter` connects the core to an application: the filter, properties, auto-configuration, startup and shutdown.

| Package in `io.github.prottayray.guardian.spring` | Contains |
|---|---|
| itself | What applications use, such as `FlowContext` |
| `internal` | The filter and its wrappers for requests and responses, and what tells the application about refused requests |
| `internal.metrics` | The metrics. Only this package and `MetricsConfiguration` know Micrometer, because applications without it do not have it |
| `internal.health` | The health, once for each version of Spring Boot, because the types have other names |
| `internal.handlers` | The handlers of the application, for the report to guardian-server. Only this package and `ReportConfiguration` know Spring MVC, because an application can use Guardian without it |
| `internal.redis` | The connection to Redis. Only this package and `RedisFactory` know Lettuce, because applications without Redis do not have it |
| `internal.security` | The user of Spring Security. Only this package and `SecurityFactory` know Spring Security, because applications without it do not have it |
| `boot` | Properties and auto-configuration |

`guardian-spring-boot-starter-test` lets people test their applications without guardian-server. Nothing in the other modules may know it, and nothing in it may have an effect in a real application.

| Package in `io.github.prottayray.guardian.spring.test` | Contains |
|---|---|
| itself | What tests use, such as `GuardianTester` |
| `internal` | Reading and checking flow files, the users of a test, and Redis in memory. The latter is in `src/redis`, because the tests of the other modules use it too |

`guardian-core/src/testFixtures` has what the tests of all modules share, such as `FakeGuardianServer`, which checks signatures like the real one.

## Rules for a library

The SDK runs inside applications that we do not know.

- **The public API stays small.** Everything else is package-private or in a package called `internal`, which applications must not use. The files in `api/` list every public type and member, and every property. `ArchitectureTest` fails when they do not match the code, so that a change to the API is always a decision. [Decision 37](docs/decisions.md#37-what-stays-the-same-in-1x) says what has to stay the same in 1.x.
- **No new dependencies without a decision.** Each one can clash with the version that the application needs. [Decision 2](docs/decisions.md#2-libraries-in-the-core) explains which ones there are and why CEL is inside the jar.
- **No request waits for guardian-server.** Loading happens on one background thread, which ends with the application.
- **A defect never reaches the application.** What runs during a request goes through `Defects`, or catches `RuntimeException | LinkageError | StackOverflowError`. [Decision 28](docs/decisions.md#28-failures-and-load) says what happens then. `DefectTest` makes one step after another fail, so add a new step there.
- **Secrets never appear** in a log, an exception, `toString`, an actuator endpoint or a metric.
- **Messages say what to change.** Someone who reads a failed start has never seen this code.

## Build and checks

```bash
./gradlew build          # everything below, plus the tests
./gradlew spotlessApply  # fix formatting
```

The build needs Java 17, and Docker for the tests with a real Redis. Gradle downloads Java 25 for the check of null when the computer does not have it. `GUARDIAN_TEST_REDIS_IMAGE=redis:6.2-alpine ./gradlew build` uses another version of Redis. The build fails when any of these reports a problem:

| Check | Enforces | Rules |
|---|---|---|
| Spotless | Formatting and unused imports | palantir-java-format, ktlint |
| Checkstyle | Naming, size, complexity, magic numbers, the form of comments | `config/checkstyle/checkstyle.xml` |
| PMD | Code smells and likely bugs | `config/pmd/ruleset.xml` |
| ArchUnit | Dependencies between packages, the public API and test names | `ArchitectureTest` in each module |
| `javac` | Compiler warnings | `-Xlint:all -Werror` |
| `checkNullness` | That only what says `@Nullable` can be null | [Null](#null) |
| `compileApiForJava11` | A public API that Java 11 can use | [Decision 1](docs/decisions.md#java-11-and-spring-boot-27) |

CI also checks the links between the documents. Run it after you move or rename a heading:

```bash
python3 .github/check_links.py
```

Fix findings rather than suppressing them. A suppression needs a comment with its reason.

### Try your change in an application

This puts all modules into the local Maven repository of your computer, with the version in `gradle.properties`, such as `1.0.0-SNAPSHOT`:

```bash
./gradlew publishToMavenLocal
```

Use this version in the application. Maven finds it by itself, and Gradle needs `mavenLocal()` in the `repositories`.

## Versions of Spring Boot and Java

The starter and `guardian-spring-boot-starter-test` are compiled against Spring Boot 3.5. Their tests are compiled and run twice, by the tasks `test` with Spring Boot 3.5 and `boot4Test` with Spring Boot 4. `check` runs both.

CI also runs all tests with the newest Java that has long-term support:

```bash
./gradlew test boot4Test -PtestJavaVersion=25
```

**To support a newer Java,** add it to `matrix.java` in [ci.yml](.github/workflows/ci.yml), and fix what fails. Versions between two with long-term support are not tested.

**The name of a module never contains a version,** of Java or of Spring Boot. A new module only comes when one jar cannot serve both, and its suffix names the real difference, such as `-javax` in [decision 1](docs/decisions.md#java-11-and-spring-boot-27).

## Dependencies

The versions of all libraries are locked, so every build uses the same ones and [OSV-Scanner](https://google.github.io/osv-scanner/) can check them for known vulnerabilities, on every push and once a week. After changing a dependency, update the lock files:

```bash
./gradlew resolveAndLockAll --write-locks
```

- When a library brings along a version with a vulnerability, raise it with a constraint. When there is no fix, add an exception with a reason and an end date to `osv-scanner.toml`.
- CEL has the same version as in guardian-server, so that both understand the same expressions. Change both together. A new library inside the jar also belongs in `THIRD-PARTY-NOTICES.txt`.
- Dependabot suggests updates once a week. Run the command above on its branch when a lock file is not up to date. Actions are pinned to a commit.

## Records

A record carries data, and can have methods about this data. What works with other objects is a final class with private fields, also when a record would be shorter. A bundle of parameters, such as `StorageSettings`, is data too.

## Null

Every package is `@NullMarked`, so nothing is null unless it says `@Nullable`. NullAway checks this for the production code.

- When something can really be null, the type says so and the code handles it. Write a test that fails without that.
- When something cannot be null and the checker does not see why, first try to write the code so that it does. `requireNonNull` is for what other code or a library guarantees. There are no suppressions.
- The checker believes libraries that say nothing about null, and cannot see what an application passes to the public API.

## Comments

Write a comment only when it says what the code cannot: a reason, a danger, a rule from outside, or a formula. When it only repeats a name or the next line, leave it out, or find a better name. One line is `// …`, and more than one is `/* … */`. Javadoc is only for what applications use: the public API, and the properties, whose descriptions become their metadata.

## Logging

Classes log through SLF4J.

| Level | Used for |
|---|---|
| `INFO` | A new configuration, a server that answers again, and requests that a flow blocks or would block |
| `WARN` | Guardian works, but not as it should |
| `ERROR` | A flow that cannot be protected |

A lasting problem is logged once, not at every refresh. Everything that a request can cause goes through `LimitedLog`, so that nobody can fill the disk with requests. Log IDs and names only, and the part of a check that failed, as it is written in the console. Never log secrets, keys, cookies, signatures, or values from requests.

## Tests

- Test behaviour, including failures. A fixed bug gets a test that fails without the change.
- `RunStoreContract` tests what every store has to guarantee. When `RunStore` or `RunLock` promises something new, add a test there, and leave what only Redis does to the tests of the package `redis`.
- `DocumentExamplesTest` compiles the Java examples of the README. With `GUARDIAN_SOURCE`, it also compiles every example in `docs/` of guardian that is a whole class, and compares the answer in the README there with a real one. Such an example shows all of its imports. Types that belong to the reader, such as `Bookings`, are in the test. Run it after a change to the public API, or to an example:

  ```bash
  GUARDIAN_SOURCE="$PWD/../guardian" ./gradlew :guardian-spring-boot-starter-test:test --tests '*DocumentExamplesTest'
  ```

- `./gradlew coverage` runs the tests with Spring Boot 3.5, and shows how much of the code they reach. Its report in `build/reports/coverage/index.html` shows every line. CI has the same in the summary of a run, and keeps the report for 7 days as `coverage`. There is no number to reach. Look for what nobody tested and what matters: security, and what happens after a failure.
- The name of a test states a condition and an outcome: `whenSecretIsRejected_thenLoadFailsAtOnce`.
- `OldCookieSearchTest` searches for an order of requests in which a stage counts twice. After a change to the rules for runs or to a script, let it search for several minutes: `./gradlew :guardian-core:test --tests '*OldCookieSearchTest' -PsearchFlows=20000 -PsearchSeed=1`.
- `hmac-vectors.json`, `delivery-examples.json`, `expression-examples.json`, `path-examples.json`, `flow-check-examples.json` and `flow-file-example.json` are copies of the files in guardian-server. Both sides test against them. `PatternSize` and its limit are copies too, because both sides have to refuse the same patterns.
- `flow-examples.json` belongs to this repository, and guardian-server has a copy. It says what Guardian does with a request, so that trying out a flow in the console shows what the SDK does. `FlowExamplesTest` of the starter sends every request to a real server with the real filter. The one of `guardian-spring-boot-starter-test` does the same with flow files, in memory and with a real Redis. After a change to the rules of a flow or to how a request is read, add or change a case, and copy the file to guardian-server.
- `sharing-examples.json` belongs to this repository too. It says when flows leave a request to each other.
- [The flow file](https://github.com/Prottay-Ray/guardian/blob/main/docs/reference/flow-file.md) is a contract with guardian-server, which exports such files. A change to it needs a new `formatVersion` when old files would mean something else.

## What runs on GitHub

| When | What | Publishes |
|---|---|---|
| Pull request, and push to `main` | All checks above, the links between documents, the scripts, the workflows, known vulnerabilities, and code scanning | Nothing |
| Every Monday | Known vulnerabilities, and code scanning | Nothing |
| Tag such as `v1.2.3` | All checks, then a proof that this workflow built the files. A signed bundle goes to Maven Central and waits there | The proof, a release on GitHub, and the files when the owner chooses **Publish** |
| Tag such as `v1.2.3-rc.1` | All checks, then the bundle without signatures, as a file of the run, and the same proof | The proof, and a release on GitHub for testing |

- **A new job** in [ci.yml](.github/workflows/ci.yml) also goes into the `needs` of `All CI checks`, because the rules for `main` ask only for that one.
- **The tests run in four jobs** at the same time, one for each combination of Java and Spring Boot, because they take most of the time. The tests of `guardian-core` are in those with Spring Boot 3.5. The one with Java 17 and Spring Boot 3.5 also measures the coverage. The other three run the code as it is, because measuring changes the classes.
- **Code scanning** skips itself in a private copy, because GitHub offers it for free only to public repositories. Its results are in the **Security** tab. You can also start it by hand.

## Releases

**Pushing a tag `v*` starts a release**, so only the owner does it, as [docs/releasing.md](docs/releasing.md) says. [release.yml](.github/workflows/release.yml) then runs all checks without any cache. The build never uploads anything by itself. Secrets come from the environment, never from a file or a Gradle property, and no job that has them runs Gradle.

When you change a script in `.github/scripts`, run their test. It uses a new key and a server on your computer, and never your own keys:

```bash
.github/scripts/test-release.sh
```

`.github/release_notes.py` comes from guardian, so change it there.

## Measurements

`./gradlew measureRequests` measures how long Guardian takes for a request. Run it before and after a change to the filter, matchers, cookies or Redis, on a computer that is not busy, and update the table in [What it costs](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/performance.md), in guardian. It is not part of the build, because the result depends on the computer.

`./gradlew measureLoad` compares an application with and without Guardian over many real connections, and `./gradlew measureEndurance` looks for leaks while flows change and everything that Guardian needs breaks. Run the first before and after the same changes, and the second after a change to threads, connections, asynchronous requests or kept bodies. Both need Docker, print what they measured, and have their results [there too](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/performance.md#under-load).

`./gradlew measureMemory` measures how much memory many flows need, and `./gradlew measureLoading` how long a start and a refresh take and what they load. Run both after a change to what a compiled version contains, and the second after a change to loading or compiling. Their results are [on the same page](https://github.com/Prottay-Ray/guardian/blob/main/docs/java-sdk/performance.md#start-and-refresh).

## Changes

- Commits do one thing each. The message says what changed for the reader and why, in plain English.
- **A change that a user can notice is finished when `docs/` in guardian says it too.**
- Every night, guardian compares settings, defaults, error codes and metrics with its reference. Run this before you push such a change, with the other repositories next to this one:

  ```bash
  GUARDIAN_SERVER_SOURCE="$PWD/../guardian-server" GUARDIAN_CONSOLE_SOURCE="$PWD/../guardian-console" \
    GUARDIAN_JAVA_SDK_SOURCE="$PWD" python3 ../guardian/.github/check_reference.py
  ```

- The README is the front page, and stays at about one screen. `docs/` here is only for people who work on the code. Other repositories link to the headings there and in `SECURITY.md`, so keep their words.
- The banners in `docs/images/` are drawn by [a script of guardian](https://github.com/Prottay-Ray/guardian/blob/main/CONTRIBUTING.md#banners). Do not edit them here.
- A document in this repository changes in the same commit as the code it describes. A changed decision goes to `docs/decisions.md` first. What users notice also goes to [CHANGELOG.md](CHANGELOG.md).
