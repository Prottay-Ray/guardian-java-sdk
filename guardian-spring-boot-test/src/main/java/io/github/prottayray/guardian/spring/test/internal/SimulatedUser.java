package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.core.internal.configuration.Flow;
import io.github.prottayray.guardian.core.internal.configuration.Stage;
import io.github.prottayray.guardian.core.internal.cookie.CookieChange;
import io.github.prottayray.guardian.core.internal.request.ContextValues;
import io.github.prottayray.guardian.spring.test.RunAssert;
import io.github.prottayray.guardian.spring.test.TestUser;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** A user with the cookies that a browser would have. */
final class SimulatedUser implements TestUser {

    /** The name of the cookie that says which user sends a request. */
    static final String COOKIE = "guardian-test-user";

    private final String id = UUID.randomUUID().toString();
    private final UserFlows flows;
    private final UserRuns runs;
    private final OlderRuns olderRuns;
    private final CookieJar jar;
    private final LastRequest lastRequest = new LastRequest();
    // Empty while the test has only one flow.
    private volatile String flowName = "";

    SimulatedUser(UserFlows flows, UserRuns runs, OlderRuns olderRuns, CookieJar jar) {
        this.flows = flows;
        this.runs = runs;
        this.olderRuns = olderRuns;
        this.jar = jar;
    }

    String id() {
        return id;
    }

    CookieJar jar() {
        return jar;
    }

    LastRequest lastRequest() {
        return lastRequest;
    }

    @Override
    public Cookie cookie() {
        return new Cookie(COOKIE, id);
    }

    @Override
    public TestUser in(String flow) {
        // Fails now and not later when there is no such flow.
        flowName = flows.choose(flow).name();
        return this;
    }

    @Override
    public TestUser after(String stage, Map<String, ?> values) {
        Flow flow = flows.choose(flowName);
        Map<String, Object> stored = new LinkedHashMap<>();
        values.forEach((name, value) -> stored.put(name, ContextValues.toStored(name, value)));
        Stage target = flows.requireRunAfter(flow, stage, stored.keySet());
        CookieChange cookie = runs.start(flow, target, stored);
        jar.put(cookie.name(), cookie.value(), cookie.maxAge());
        return this;
    }

    @Override
    public TestUser letTimePass(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Time cannot go back");
        }
        jar.letTimePass(duration, (name, value) -> {
            long flowId = Long.parseLong(name.substring(runs.cookiePrefix().length()));
            return olderRuns.makeOlder(flows.scope(), flowId, value, duration);
        });
        return this;
    }

    /** What AssertJ calls for {@code assertThat(user)}. */
    @Override
    public RunAssert assertThat() {
        return new RunAssert(this, runs.stateOf(flows.choose(flowName), jar.current(), lastRequest.hint()));
    }

    @Override
    public String toString() {
        return "TestUser[" + id + "]";
    }
}
