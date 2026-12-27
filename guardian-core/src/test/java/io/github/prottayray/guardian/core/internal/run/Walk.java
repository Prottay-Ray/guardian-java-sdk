package io.github.prottayray.guardian.core.internal.run;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.configuration.TestConfiguration;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.log.LimitedLog;
import io.github.prottayray.guardian.core.internal.redis.RedisStores;
import io.github.prottayray.guardian.fixture.FlowBuilder;
import io.github.prottayray.guardian.fixture.SampleFlow;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A user who walks through flows. Runs are kept in memory, as a browser keeps them in cookies. */
final class Walk {

    final Map<Long, Run> runs = new HashMap<>();
    private final TestConfiguration configuration;
    private Instant now = Instant.parse("2026-12-25T12:00:00Z");
    private RequestDecision last;

    Walk(FlowBuilder... flows) {
        configuration = new TestConfiguration(build(flows));
    }

    void publish(FlowBuilder... flows) {
        configuration.publish(build(flows));
    }

    private static SampleFlow[] build(FlowBuilder... flows) {
        return Arrays.stream(flows).map(FlowBuilder::build).toArray(SampleFlow[]::new);
    }

    void waitFor(Duration duration) {
        now = now.plus(duration);
    }

    /** Sends a request that succeeds when it is not blocked. */
    Optional<Verdict> post(String stage) {
        return post(stage, Map.of(), true);
    }

    Optional<Verdict> post(String stage, Map<String, ?> body, boolean succeeds) {
        Map<String, Object> request = Map.of("method", "POST", "path", "/" + stage, "body", body);
        RequestCheck check = new RequestCheck(
                request,
                this::find,
                RedisStores.none().forScope(new KeyScope(1, null)),
                new RunOwners(Caller.notAsked(), new LimitedLog()),
                new Moment(now, Instant.MIN));
        List<FlowResult> results = configuration.current().orElseThrow().flows().stream()
                .flatMap(flow -> check.check(flow).stream())
                .toList();
        last = new RequestDecision(results);
        if (succeeds) {
            last.executions()
                    .forEach(result -> result.execution()
                            .succeed(result.execution().context(), now)
                            .ifPresentOrElse(
                                    run -> runs.put(result.flow().id(), run),
                                    () -> runs.remove(result.flow().id())));
        }
        return last.blockedWith();
    }

    private FoundRun find(long flowId) {
        Run run = runs.get(flowId);
        return run == null || run.isExpired(now) ? FoundRun.none("no run") : FoundRun.of(run);
    }

    /** Sends requests that all have to pass. */
    Walk pass(String... stages) {
        for (String stage : stages) {
            assertThat(post(stage)).as(stage).isEmpty();
        }
        return this;
    }

    /** What the log says about the last request. */
    List<String> problems() {
        return last.problems().stream().map(result -> result.problem().text()).toList();
    }

    long numberOfResults() {
        return last.results().size();
    }
}
