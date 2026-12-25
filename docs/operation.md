# Run Guardian in production

## Metrics

With the actuator of Spring Boot, Guardian adds its metrics and health to those of your application. There is nothing to set up, and without the actuator nothing is missing.

| Question | Metric |
|---|---|
| How many requests does a flow let through, block, or would it block, and why? | `guardian_requests_total`, with the result `allowed`, `blocked`, `would_block` in `MONITOR`, or `not_checked` in `DISABLED` |
| Do stages succeed, and are their runs saved? | `guardian_stages_total`, with the result `done`, `not_done` when the application failed, or `not_saved` |
| How much time does Guardian add? | `guardian_overhead_seconds`, with the step `match` for requests of no flow, `check` before your code and `save` after it. The time of your code is not in it, nor the time that a client takes to send the body |
| Does Redis answer, and how fast? | `guardian_redis_calls_seconds`, with the result `succeeded` or `failed` |
| Can Guardian use Redis? | `guardian_redis_available` is 1. `guardian_redis_paused` is 1 from the fifth failure in a row until Redis answers a request again |
| How old are the flows? | `guardian_configuration_age_seconds`. It is infinite when there are none. After a start from saved flows, it counts from when they were saved |
| Does refreshing work? | `guardian_configuration_refreshes_total`, with the result `succeeded` or `failed` and a reason such as `unreachable` or `rejected` |
| Which versions cannot be used? | `guardian_unusable_versions` has the value 1 for each |
| Did a `FlowRefusalListener` miss something? | `guardian_refusals_dropped_total` |

These are the names in Prometheus. In Micrometer, they have dots, such as `guardian.requests`. Flows are in the labels `flow` and `flow_id`, and stages in `stage`. No label contains a value of a request, a user or a run.

The label `reason` of `guardian_requests_total`:

| Reason | What was wrong |
|---|---|
| `no_run` | The user has not started the flow, or the run has expired |
| `owner` | The run belongs to another user, or to a user while nobody is signed in |
| `order`, `repetition` | The stage cannot come now, or not this often |
| `too_early`, `too_late` | The time since the stage before |
| `request_check` | The request check failed |
| `matcher` | A request matcher failed, so nobody knows which stage it is |
| `body_too_large` | An expression needs a body that is larger than `guardian.body.max-request-size` |
| `busy` | Another request of the same run is being handled |
| `unavailable` | Guardian cannot check the request, for example because Redis does not answer |

**Before you change a flow from `MONITOR` to `ENFORCE`,** look at `would_block`. These requests would fail. Alerts that are worth having:

```text
guardian_configuration_age_seconds > 600
guardian_redis_available == 0
guardian_unusable_versions > 0
increase(guardian_stages_total{result="not_saved"}[10m]) > 0
```

For percentiles, set `management.metrics.distribution.percentiles-histogram.guardian.overhead=true`.

## Health

`/actuator/health` has a part `guardian`. It is `UP`, or `UNKNOWN` when something needs attention, and its details say what. It is never `DOWN`, because Guardian must not take your application out of service. `management.health.guardian.enabled=false` removes it.

## Log

The log has every reason for which requests are refused. When there are many, it has the first 5 of each kind in a minute, and then their number. The same holds for warnings and errors that requests cause, so nobody can fill your disk with requests.

## React to refused requests

To react in your application, for example to alert somebody, declare a bean:

```java
@Bean
FlowRefusalListener alertOnRefusals() {
    return refusal -> {
        if (refusal.blocked()) {
            alerts.send(refusal.flowName() + ": " + refusal.reason());
        }
    };
}
```

It runs in a thread of its own, so it can neither delay nor break a request. Never tell the client the reason: it can show somebody who guesses that a value exists. When a listener is so slow that 1,000 refusals wait for it, it does not hear about more.

## What it costs

The time that Guardian adds to a request, with 50 flows of 15 stages in one service and 20 versions of each flow:

| Request | Median | 99% are faster than |
|---|---|---|
| Belongs to no flow | 0.08 ms | 0.1 ms |
| A stage with `CLIENT` storage | 0.14 ms | 0.3 ms |
| A stage with `SERVER` storage, Redis on the same computer | 0.64 ms | 1.2 ms |
| A stage that finds its run with a lookup, Redis on the same computer | 0.97 ms | 2.1 ms |

Measured with `./gradlew measureRequests` on an Apple M1 Pro with Java 17, while other programs were running. Counting the metrics is included, and makes no difference that can be measured.

Most of the time with Redis is waiting for it: a stage with `SERVER` storage asks it twice, and one with a lookup three times. When your Redis is further away, add this many round trips.

**The slowest 1% depends on what else the computer does.** Earlier measurements had up to 8 ms for lookups. This did not happen again on a computer that was less busy, so its cause is not proven, but this is what we know:

- Three other programs that each keep a core busy raise the slowest 1% of a plain `PING`, without Guardian, from 0.24 to 0.9 ms. Those of `SERVER` stages and of lookups both rise to about 2.4 ms, and the medians stay the same.
- It is not the script of the lookup. Its slowest 1% takes as long as that of the other scripts, 0.4 ms, and the few slow requests waited in any of them.
- It is not the garbage collector. It needs about 10 ms for 2,000 lookups together.

The flows themselves need little memory:

| 50 flows with 20 versions of 15 stages | Memory |
|---|---|
| All versions have the same expressions | 13 MB |
| Each version changes the expressions of one stage | 22 MB |
| Each version changes all expressions | 151 MB |

Measured with `./gradlew measureMemory` and Java 17. Guardian only keeps versions that a run can still have, at most 31 days after they were replaced.

**Let every request matcher begin with the method and the path,** such as `request.method == 'POST' && request.path.startsWith('/bookings/')`. Guardian then rules out most of them without running the expression. It understands `==`, `startsWith` and `endsWith` with a fixed text, joined with `&&` and `||`. Any other matcher, for example with `matches`, costs about 0.002 ms for every request of the application.
