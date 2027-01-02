# Run Guardian in production

## Metrics

With the actuator of Spring Boot, Guardian adds its metrics and health to those of your application. There is nothing to set up, and without the actuator nothing is missing.

| Question | Metric |
|---|---|
| How many requests does a flow let through, block, or would it block, and why? | `guardian_requests_total`, with the result `allowed`, `blocked`, `would_block` in `MONITOR`, or `not_checked` in `CONTEXT_ONLY` |
| Do stages succeed, and are their runs saved? | `guardian_stages_total`, with the result `done`, `not_done` when the application failed, or `not_saved` |
| How much time does Guardian add? | `guardian_overhead_seconds`, with the step `match` for requests of no flow, `check` before your code and `save` after it. The time of your code is not in it, nor the time that a client takes to send the body |
| Does Redis answer, and how fast? | `guardian_redis_calls_seconds`, with the result `succeeded` or `failed` |
| Can Guardian use Redis? | `guardian_redis_available` is 1. `guardian_redis_paused` is 1 from the fifth failure in a row until Redis answers a request again |
| How old are the flows? | `guardian_configuration_age_seconds`. It is infinite when there are none. After a start from saved flows, it counts from when they were saved |
| Does refreshing work? | `guardian_configuration_refreshes_total`, with the result `succeeded` or `failed` and a reason such as `unreachable`, or `rejected` when guardian-server refuses the credential |
| Which versions cannot be used? | `guardian_unusable_versions` has the value 1 for each, and [its label `effect`](#when-a-version-cannot-be-used) says what this means for requests |
| Which flows have a setting that this SDK cannot read? | `guardian_unreadable_settings` has the value 1 for each. `effect` is `last_setting` when the flow goes on with the last one, or `unprotected` when there is none, so that nothing enforces the flow here |
| Which keys does this instance accept, and which one does it use? | `guardian_keys` has the value 1 for each key, with the labels `key_id`, `fingerprint` and `active`. [Compare them when you replace a key](#replace-the-key) |
| Did a `FlowRefusalListener` miss something? | `guardian_refusals_dropped_total` |

These are the names in Prometheus. In Micrometer, they have dots, such as `guardian.requests`. Flows are in the labels `flow` and `flow_id`, stages in `stage`, and versions in `version`. No label contains a value of a request, a user or a run.

The label `reason` of `guardian_requests_total`:

| Reason | What was wrong |
|---|---|
| `no_run` | The user has not started the flow, or the run has expired |
| `outdated` | The client sent an older state of a run with server-side storage, which has moved on since then or ended. Mostly a step was sent again after it was done |
| `owner` | The run belongs to another user, or to a user while nobody is signed in |
| `before_enforce` | The flow is enforced now, but its run broke a rule in `MONITOR`, or moved on in `CONTEXT_ONLY`. The user has to start again |
| `order`, `repetition` | The stage cannot come now, or not this often |
| `too_early`, `too_late` | The time since the stage before |
| `request_check` | The request check failed |
| `matcher` | A request matcher failed, so nobody knows which stage it is |
| `body_too_large` | An expression needs a body that is larger than `guardian.body.max-request-size` |
| `busy` | Another request of the same run is being handled |
| `unavailable` | Guardian cannot check the request, for example because Redis does not answer. With `result="not_checked"` and the flow `unknown`, [it passed unchecked](#requests-that-passed-unchecked) |

Alerts that are worth having:

```text
guardian_configuration_age_seconds > 600
increase(guardian_configuration_refreshes_total{reason="rejected"}[10m]) > 0
guardian_redis_available == 0
guardian_unusable_versions{effect!="waiting"} > 0
guardian_unreadable_settings > 0
increase(guardian_stages_total{result="not_saved"}[10m]) > 0
increase(guardian_requests_total{result="not_checked",reason="unavailable"}[10m]) > 0
```

### Requests that passed unchecked

When Guardian has a defect before it knows whether a request belongs to a flow, the request passes, **also if its flow is enforced**. Otherwise a defect would stop your whole application. **This does not depend on what a client sends:** Guardian reads a request only while it asks a flow, and an enforced flow answers 503 when that fails. The last alert above tells you, and the log has an error that begins with `A request was not checked and passed`.

The usual reason is a library in a version that does not fit, and then the error names a `NoSuchMethodError` or a `NoClassDefFoundError`. Go back to the last release of your application, or to the versions of Spring Boot. [Decision 28](decisions.md#28-failures-and-load) has all cases.

### Traffic of each version

`guardian_requests_total` and `guardian_stages_total` have the label `version`, with the number that the console shows, such as `7`:

| The request | `version` |
|---|---|
| Has a run | The version of the run, which can be older than the published one |
| Starts a run, or has none that it can continue | The version that new runs use |
| Has a run whose version nobody knows, or comes while this application can use no version. For example, a version is not loaded yet, or Redis does not answer | `unknown` |

This shows how many requests per second each version of a flow gets, over all instances:

```text
sum by (flow, flow_id, version) (rate(guardian_requests_total[5m]))
```

After a publication, the new version rises and the old one falls to nothing, once its last runs have ended. This shows whether a new version blocks a larger part of its requests than the one before:

```text
sum by (flow, flow_id, version) (rate(guardian_requests_total{result=~"blocked|would_block"}[5m]))
  / sum by (flow, flow_id, version) (rate(guardian_requests_total[5m]))
```

**A series only exists after its first request, and goes away with its version:** when no run can have the version any more, or when the flow is renamed or no longer runs here. [What the series cost](#series-of-the-metrics) says how many there can be.

### When a version cannot be used

This mostly means that the version needs a newer SDK. `guardian_unusable_versions` has two labels that say how urgent it is. `mode` is `enforce`, `monitor`, `context_only`, or `off` for a flow that is switched off, and `effect` is one of these:

| `effect` | What happens to requests |
|---|---|
| `older_version` | New runs go on with an older version. The flow protects its requests, but with the older rules |
| `unavailable` | There is no older one. In `ENFORCE`, all requests for its stages in this application get 503 |
| `unprotected` | **Nothing protects at least one stage.** Not even its request matcher can be read, so its requests pass, also in `ENFORCE` |
| `runs_in_progress` | New runs do not need it. Only the requests of runs that already have it get 503 |
| `waiting` | Nothing changes. A new version waits until every instance can use it, and this application cannot. The console names it |

Two alerts that should wake somebody up:

```text
guardian_unusable_versions{mode="enforce",effect="unprotected"} > 0
guardian_unusable_versions{mode="enforce",effect="unavailable"} > 0
```

The way out is the same for all of them: update the SDK of this application, or publish an older version again. The log and the health have the same details.

For percentiles, set `management.metrics.distribution.percentiles-histogram.guardian.overhead=true`.

## A flow blocks requests that it should not

The best way is to change the mode of the flow to `MONITOR` in the console. It applies in all services within 30 seconds. When you cannot do this, for example because the flow belongs to another team that sleeps:

1. **Find the ID of the flow.** It is in the log, after its name: `Flow "Pay for a booking" (ID 12) blocked a request ...`. It is also the label `flow_id` of the metrics.
2. **Set `guardian.monitored-flows=12`** and restart the application. Several IDs are separated by commas. As an environment variable, it is `GUARDIAN_MONITOREDFLOWS`, without an underscore between the words.
3. **Look at the log.** A warning names the flows that this application only monitors, and another one the IDs that it does not know.

This application then blocks nothing because of this flow. Everything else goes on: it reports `would_block`, and the values of the flow are there. No other flow changes, and nothing ever gets stricter.

**Other services still enforce the flow.** They also block users whose run broke a rule in this application. To stop this, set the property in all services of the flow.

When the reason is gone, remove the property and restart. Users whose run broke a rule in the meantime have to start the flow again, [as after `MONITOR`](#change-the-mode-of-a-flow). The health shows `monitoredFlows`, and the console shows it too, so nobody forgets it.

## Switch Guardian off

When Guardian itself has to go, and not only one flow, set `guardian.enabled=false`, or the environment variable `GUARDIAN_ENABLED=false`, and restart the application. To keep the values and the reports, [only monitor the flows](#a-flow-blocks-requests-that-it-should-not) instead.

| Part | With `guardian.enabled=false` |
|---|---|
| Requests | All pass, also those that `ENFORCE` would block. **Nobody checks their order and their values any more** |
| Cookies of Guardian | Not read, not set and not removed |
| `FlowContext` | Still there, so your code starts. `get` returns nothing, `runs()` is empty, and `put` has no effect |
| guardian-server and Redis | No connection, and no thread of Guardian |
| Metrics and health | Nothing of Guardian, so alerts on its metrics stay silent |
| All other properties of Guardian | Not read, so they can also be missing or wrong |

A warning at every start says it:

```text
Guardian is switched off by the property guardian.enabled. No request is checked, and FlowContext has no values. ...
```

**Other services of a flow still enforce it.** A stage in this application no longer moves the run on, with client-side and with server-side storage. So the other services block these users at their next stage: with `FLOW_RUN_NOT_FOUND` when the flow begins in this application, otherwise with `FLOW_VIOLATION`. A stage here that should count exactly once can be done again and again. To stop a whole flow:

1. **Change it to `MONITOR` in the console, or switch it off there.** This applies in all services within 30 seconds.
2. **When you cannot, set `guardian.enabled=false` in all services of the flow.** Until all their instances have restarted, those with Guardian still block users who were at one without it. The same is true while the instances of a single service restart one after the other.

To switch Guardian on again, remove the property and restart. Users who did a stage in the meantime have to start the flow again.

**In a native image, the property is fixed when you build it.** Setting it to `false` later does not switch Guardian off, and a warning at every start says that it is still on. Build a new image with `guardian.enabled=false`, or use one of the other ways. The same is true on the JVM with `spring.aot.enabled=true`.

## Change the mode of a flow

The new mode applies with the next refresh, after 30 seconds at most, also to users who are in the middle of the flow.

The console calls the modes "Monitor", "Enforce" and "No checks". The last one is `CONTEXT_ONLY`.

| Change | Who has to start the flow again |
|---|---|
| `MONITOR` to `ENFORCE` | Only users whose run broke a rule. Nobody else notices anything |
| `CONTEXT_ONLY` to `ENFORCE` | Everybody who did a stage in `CONTEXT_ONLY`, because Guardian checked nothing there |
| To `MONITOR` or `CONTEXT_ONLY` | Nobody |

Without this, somebody could pay too little before the change, and confirm after it. Blocked requests of these runs have the reason `before_enforce`. They end when the users start again, or when their runs expire.

**Publish the first version of a flow in `MONITOR`.** When it starts, some people are in the middle of the flow, and Guardian does not know their earlier steps. In `ENFORCE` they would be blocked. The same happens to those whose steps reach different instances while these start the version, mostly up to 5 seconds apart. In `MONITOR`, the log and the metrics say `would block` for them, for as long as the time limits of the stages allow somebody to be in the middle. So wait that long before you judge these reports. [Decision 5](decisions.md#the-first-version-of-a-flow) has the details.

1. **From `CONTEXT_ONLY`, change to `MONITOR` first.** Wait until the runs from before have ended. This takes as long as your flow usually does.
2. **In `MONITOR`, look at `guardian_requests_total` with the result `would_block`.** These requests would fail. Correct the flow or the application until only those are left that should fail.
3. **Change to `ENFORCE`,** and look at `blocked`.

When users go back and forth through a loop to the first stage, they keep their run, and what it did before.

### Flows that share a request

Two flows of a project share a request, and both are in `MONITOR`. Each reports `would_block` for the users of the other one, with the reason `no_run`, because only an enforced flow can let a request pass for another. So these reports do not say that something is wrong. To enforce both:

1. Look at the reports of both flows for all other reasons and for all other stages. They have to be clean.
2. Change both flows to `ENFORCE` right after each other, at a quiet time. Until an instance knows both changes, the flow that changed first blocks the shared request for users of the other one. Instances ask for changes every 30 seconds, so this ends at the latest 30 seconds after the second change. Nothing is lost: these users can send the request again.

## Replace the key

Replace the key that protects the cookies in three steps, so that no user notices. Each step is a deployment of **all services of the flows**, and the metric `guardian_keys` says when it is complete everywhere. The examples replace `k1` with `k2`. `job` stands for the label that your instances have in Prometheus.

1. **Add the new key.** Create it with `openssl rand -base64 32`, put it into `GUARDIAN_KEYS_K2`, and set `guardian.active-key-id=k1`, so that the old one is still used. The step is complete when every instance accepts the new key. This shows instances that do not have it yet:

   ```text
   guardian_keys{key_id="k1"} unless on (job, instance) guardian_keys{key_id="k2"}
   ```

   Also check that it is the same key everywhere. This has to be 1:

   ```text
   count(count by (fingerprint) (guardian_keys{key_id="k2"}))
   ```

2. **Use the new key.** Set `guardian.active-key-id=k2`. The step is complete when this shows nothing:

   ```text
   guardian_keys{key_id="k1",active="true"}
   ```

3. **Remove the old key,** but not before the last run that has it has ended: 24 hours after step 2 was complete when all flows only use `CLIENT` storage, otherwise after the longest time that a run can stay in Redis, which is never more than 30 days. The step is complete when this shows nothing:

   ```text
   guardian_keys{key_id="k1"}
   ```

**Do not begin step 2 early.** An instance without the new key cannot read the cookies that the others write, so its users would have to start again. The queries only see instances that Prometheus asks, so compare their number with the number that should be running.

The fingerprint is the one in the log at the start. It says nothing about the key. When you replace the key because somebody else has it, do not wait in step 3: remove the old one at once. All users in the middle of a flow then start again.

## Health

`/actuator/health` has a part `guardian`. It is `UP`, or `UNKNOWN` when something needs attention, and its details say what. It is never `DOWN`, because Guardian must not take your application out of service. `management.health.guardian.enabled=false` removes it.

When `refreshFailed` is there, the last flows stay in use, and changes in the console do not reach this application. This is also so after a start with saved flows. `upToDateAt` says how old they are.

## Log

The log has every reason for which requests are refused. When there are many, it has the first 5 of each kind in a minute, and then their number. The same holds for warnings and errors that requests cause, so nobody can fill your disk with requests.

```text
Flow "Pay for a booking" (ID 12) blocked a request for stage "Pay" of version 7: it cannot follow stage "Book"
```

In `MONITOR`, the same line says `would block` instead of `blocked`, and the request passes:

```text
Flow "Pay for a booking" (ID 12) would block a request for stage "Pay": the request has no cookie of this flow
```

**The version is the one of the run,** which can be older than the published one: a run keeps the version that it started with. So look at this version in the console when you want to know which rule was meant. There is no version when the request has no run.

When a request check fails, the log names the part that failed. The parts are what `&&` joins:

```text
its request check failed. It is not true that request.body.price == context.price
```

This is the text of the expression from the console, at most 200 characters of it. The log never has the values of the request. So never write a secret into an expression.

**A text and a number are never equal.** `"4111"` from a path or a form is not `4111` from JSON. When this is the reason, the log says so, and also when an expression fails because it joins or orders the two. `string(context.tripId)` makes a text of the number.

**"No handler of this application fits stage ..."** means that a matcher has a method or a path that the application does not answer, so nobody can do the stage. The log names the first 5 and counts the others, and the console shows them all. Compare the two: Guardian sees the path with `spring.mvc.servlet.path`, but without `server.servlet.context-path`. Guardian only says this when it is certain, and says nothing for an application whose handlers it cannot see, such as one with functional endpoints. The one exception is a filter of yours that answers some of all paths itself. Then the warning is wrong, and goes away in the console once somebody has done the stage. [Decision 39](decisions.md#39-what-an-instance-reports) has the details.

## React to refused requests

To react in your application, for example to alert somebody, declare a bean:

```java
import io.github.prottayray.guardian.spring.FlowRefusalListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class GuardianAlerts {

    // Alerts is a class of your application.
    @Bean
    FlowRefusalListener alertOnRefusals(Alerts alerts) {
        return refusal -> {
            if (refusal.blocked()) {
                alerts.send(refusal.flowName() + ": " + refusal.reason());
            }
        };
    }
}
```

It runs in a thread of its own, so it can neither delay nor break a request. Never tell the client the reason: it can show somebody who guesses that a value exists. When a listener is so slow that 1,000 refusals wait for it, it does not hear about more.

## What it costs

The time that Guardian adds to a request, with 50 flows of 15 stages in one service and 20 versions of each flow:

| Request | Median | 99% are faster than |
|---|---|---|
| Belongs to no flow | 0.02 ms | 0.02 ms |
| A stage with client-side storage | 0.09 ms | 0.1 ms |
| A stage with server-side storage, Redis on the same computer | 0.56 ms | 1.1 ms |
| A stage that finds its run with a lookup, Redis on the same computer | 0.86 ms | 1.6 ms |

Measured with `./gradlew measureRequests` on an Apple M1 Pro with Java 17, while other programs were running. Counting the metrics is included, and makes no difference that can be measured.

Most of the time with Redis is waiting for it: a stage with server-side storage asks it twice, and one with a lookup three times. When your Redis is further away, add this many round trips.

**The slowest 1% depends on what else the computer does.** Earlier measurements had up to 8 ms for lookups. This did not happen again on a computer that was less busy, so its cause is not proven, but this is what we know:

- Three other programs that each keep a core busy raise the slowest 1% of a plain `PING`, without Guardian, from 0.24 to 0.9 ms. Those of stages with server-side storage and of lookups both rise to about 2.4 ms, and the medians stay the same.
- It is not the script of the lookup. Its slowest 1% takes as long as that of the other scripts, 0.4 ms, and the few slow requests waited in any of them.
- It is not the garbage collector. It needs about 10 ms for 2,000 lookups together.

### Under load

The same flows in a real application with Tomcat, compared with the same application without Guardian. Many users with a connection each send 3,000 requests in a second together:

| Request, with and without Guardian | Median, 200 connections | Median, 1,000 connections | Processor time | Garbage |
|---|---|---|---|---|
| Belongs to no flow | 0.5 and 0.4 ms | 0.5 and 0.6 ms | 0.3 and 0.2 ms | 26 and 23 KB |
| A stage with client-side storage | 0.6 and 0.5 ms | 0.7 and 0.7 ms | 0.4 and 0.2 ms | 98 and 23 KB |
| A stage with server-side storage | 1.5 and 0.7 ms | 1.6 and 0.5 ms | 0.3 and 0.2 ms | 125 and 23 KB |

- **Without Redis, the time that a user waits does not change measurably.** Differences of 0.2 ms in both directions are chance: the computer had other work too.
- **The slowest 1%** took 4 to 13 ms with Guardian, and 4 to 9 ms without. In one earlier run, those of stages with server-side storage with 200 connections took 49 ms. We do not know why, and it did not happen again in four later runs.
- **Memory:** after the load, the application held 63 MB with Guardian and 36 MB without.
- The garbage is short-lived. Collecting it took about 0.001 ms for each request.

The second of two runs of `./gradlew measureLoad`, on an Apple M1 Pro with Java 17. It takes about 3 minutes and needs Docker.

### Over a long time

`./gradlew measureEndurance` does in 5 minutes what else takes months. Two applications get a new version of 10 flows every second, while Redis is slow, silent, cut off, fails over and restarts, and guardian-server goes away and comes back. Meanwhile 40 users of each application send requests of all kinds, and half of them hang up in the middle of every second request.

| After | Heap | Other memory | Threads | Open files | Connections to Redis |
|---|---|---|---|---|---|
| 29 versions of each flow | 38.6 and 41.5 MB | 107 and 109 MB | 85 and 90 | 142 and 142 | 1 for each application |
| 169 versions of each flow | 39.7 and 41.8 MB | 113 and 116 MB | 87 and 100 | 142 and 142 | 1 for each application |

Each second column is an application that finds Redis through Sentinel. After every round, all flows worked again without a restart. While Redis was away, stages with server-side storage were answered with 503, as [When something goes wrong](troubleshooting.md) says.

### Memory of the flows

The flows themselves need little memory:

| 50 flows with 20 versions of 15 stages | Memory |
|---|---|
| All versions have the same expressions | 15 MB |
| Each version changes the expressions of one stage | 25 MB |
| Each version changes all expressions | 166 MB |

Measured with `./gradlew measureMemory` and Java 17. Guardian only keeps versions that a run can still have, which is at most 31 days after they were replaced, and much shorter for flows whose runs end soon.

**Let every request matcher begin with the method and the path,** such as `request.method == 'POST' && request.path.startsWith('/bookings/')`. Guardian then rules out most of them without running the expression. It understands `==`, `startsWith` and `endsWith` with a fixed text, and `==` with a part of `request.segments` or their number, joined with `&&` and `||`. Any other matcher, for example with `matches`, costs about 0.002 ms for every request of the application.

### Series of the metrics

Each instance has its own series. A stage of a version has two when all goes well, `allowed` and `done`, and one more for each other result and reason that happens. Only versions that had requests count:

| 50 flows with 15 stages | Series |
|---|---|
| One version of each flow has requests | 1,500 |
| 20 versions of each flow had requests at every stage | 30,000 |

30,000 series need 18 MB of memory in the application, and Prometheus loads 3.6 MB in 0.06 s. They make no request slower. This many are rare: 20 versions are only there at once when somebody publishes the flow 20 times in a month.

When they are too many for your Prometheus, take the label `version` away from these two metrics with a `MeterFilter` of Micrometer. All versions then share a counter.

### Start and refresh

What loading the flows costs, with 5 versions of each flow, 5 stages in each version, and a server on the same computer that answers at once:

| | 1 flow | 20 flows | 200 flows |
|---|---|---|---|
| Until the application can protect its flows | 0.2 s | 0.3 s | 0.6 s |
| Loaded for this, packed | 1 KB | 4 KB | 29 KB |
| Older versions, loaded afterwards in the background | 0.01 s, 1 KB | 0.07 s, 4 KB | 0.2 s, 33 KB |
| A refresh without a change | 1 ms, no content | 1 ms, no content | 1 ms, no content |
| A refresh after one flow has a new version | 11 ms, 1 KB | 13 ms, 1 KB | 24 ms, 6 KB |
| The saved copy | 5 KB | 88 KB | 0.9 MB |

Measured with `./gradlew measureLoading` on an Apple M1 Pro with Java 17, while other programs were running. The flows of this measurement are very alike, so they pack better than real ones. The first row includes about 0.1 s for the first expression. It is mostly Java loading classes, and does not depend on the flows. A refresh happens on the background thread, so no request waits for it.
