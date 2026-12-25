package io.github.prottayray.guardian.spring.test;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.Map;
import org.assertj.core.api.AssertProvider;

/**
 * Somebody who sends requests to the application, with the runs that their browser would have. Use it with
 * {@code assertThat(user)} to see where the run is.
 */
public interface TestUser extends AssertProvider<RunAssert> {

    /**
     * The cookie that every request of this user has to send. It always stays the same, and the runs follow the
     * responses.
     */
    Cookie cookie();

    /** The same as {@link #cookie()}, as the value of the header {@code Cookie}. */
    default String cookieHeader() {
        return cookie().getName() + "=" + cookie().getValue();
    }

    /**
     * Chooses the flow that all other methods mean. Only needed when the test has several flows.
     *
     * @param flow the name of the flow
     * @return the same user
     */
    TestUser in(String flow);

    /** The same as {@link #after(String, Map)}, without values. */
    default TestUser after(String stage) {
        return after(stage, Map.of());
    }

    /**
     * Starts a run that has just done a stage, as often as the stage requires. The stage can belong to another service.
     *
     * @param stage the name of the stage
     * @param values what the context of the run has after the stage
     * @return the same user
     * @throws IllegalArgumentException when no run could be there with these values
     */
    TestUser after(String stage, Map<String, ?> values);

    /**
     * Makes all runs of this user older, as if the user had waited. Nobody has to wait for it, and other users do not
     * notice it.
     *
     * @return the same user
     */
    TestUser letTimePass(Duration duration);
}
