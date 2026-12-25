package io.github.prottayray.guardian.spring.test.internal;

import io.github.prottayray.guardian.spring.test.GuardianTester;
import io.github.prottayray.guardian.spring.test.TestUser;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** All users of an application context. */
final class Users implements GuardianTester {

    private final Map<String, SimulatedUser> known = new ConcurrentHashMap<>();
    private final UserFlows flows;
    private final UserRuns runs;
    private final OlderRuns olderRuns;
    private final InstantSource time;

    Users(UserFlows flows, UserRuns runs, OlderRuns olderRuns, InstantSource time) {
        this.flows = flows;
        this.runs = runs;
        this.olderRuns = olderRuns;
        this.time = time;
    }

    @Override
    public TestUser newUser() {
        SimulatedUser user = new SimulatedUser(flows, runs, olderRuns, new CookieJar(time));
        known.put(user.id(), user);
        return user;
    }

    UserFlows flows() {
        return flows;
    }

    UserRuns runs() {
        return runs;
    }

    /** What the names of all cookies of Guardian start with. */
    String cookiePrefix() {
        return runs.cookiePrefix();
    }

    SimulatedUser withId(String id) {
        SimulatedUser user = known.get(id);
        if (user == null) {
            throw new IllegalStateException("The user of this request was created in another application context."
                    + " Take the GuardianTester from the same test");
        }
        return user;
    }
}
