package io.github.prottayray.guardian.core.internal.redis;

import static io.github.prottayray.guardian.core.internal.redis.World.send;
import static io.github.prottayray.guardian.core.internal.redis.World.succeed;
import static io.github.prottayray.guardian.fixture.FlowBuilder.flow;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.prottayray.guardian.core.internal.cookie.RequestCookies;
import io.github.prottayray.guardian.core.internal.expression.LazyValues;
import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import io.github.prottayray.guardian.core.internal.request.IncomingRequest;
import io.github.prottayray.guardian.core.internal.run.Caller;
import io.github.prottayray.guardian.core.internal.run.RunLock;
import io.github.prottayray.guardian.core.internal.run.RunStore;
import io.github.prottayray.guardian.core.internal.run.Verdict;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// A defect must not keep a run locked, because its user could not go on for up to an hour.
class DefectTest {

    private World world;
    private Map<String, String> cookies = Map.of();

    private void start(String mode) {
        world = new World(flow(1).mode(mode)
                .stage("book", "storagePolicy", "SERVER")
                .stage(
                        "pay",
                        "storagePolicy",
                        "SERVER",
                        "responseValidator",
                        "response.statusCode == 200 && request.body.id == 1")
                .stage("confirm"));
        cookies = succeed(send(world.newInstance(), cookies, "book").orElseThrow(), cookies);
    }

    @Test
    void whenAnswerWithLockGetsLostInDefect_thenLockIsReleased() {
        start("ENFORCE");
        world.redis.defects = 1;

        assertThat(send(world.newInstance(), cookies, "pay").orElseThrow().blockedWith())
                .contains(Verdict.UNAVAILABLE);

        assertRunIsFree();
    }

    @ParameterizedTest
    @ValueSource(strings = {"run", "now"})
    void whenCheckFailsAfterLocking_thenLockIsReleased(String method) {
        start("ENFORCE");
        FlowGuard broken = world.newInstance(store -> withBrokenLocks(store, method));

        assertThat(send(broken, cookies, "pay").orElseThrow().blockedWith()).contains(Verdict.UNAVAILABLE);

        assertRunIsFree();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENFORCE", "MONITOR", "CONTEXT_ONLY"})
    void whenPreparingRequestFails_thenOnlyEnforcedFlowBlocksItAndLockIsReleased(String mode) {
        start(mode);

        // The check of the response needs the body, so it is read before the handler.
        GuardedRequest request = sendWithBody(() -> {
                    throw new NoSuchMethodError("This is a defect");
                })
                .orElseThrow();

        assertThat(request.blockedWith())
                .isEqualTo("ENFORCE".equals(mode) ? Optional.of(Verdict.UNAVAILABLE) : Optional.empty());
        assertThat(request.canMoveRuns()).isFalse();
        assertThat(world.refused).hasSize("CONTEXT_ONLY".equals(mode) ? 0 : 1);
        assertRunIsFree();
    }

    // Redis has saved the run, and only its answer got lost, so the next stage is possible.
    @Test
    void whenSavingFails_thenLockIsReleased() {
        start("ENFORCE");
        GuardedRequest request = sendWithBody(() -> Map.of("id", 1L)).orElseThrow();
        world.redis.defects = 1;

        assertThat(request.complete(200, Map.of("statusCode", 200L))).isEmpty();

        assertThat(world.redis.defects).isZero();
        assertThat(send(world.newInstance(), cookies, "confirm").orElseThrow().blockedWith())
                .isEmpty();
    }

    // The handler has done its work, so the client still gets its response.
    @Test
    void whenCookiesCannotBeMade_thenNoneIsSetAndStageCountsAsNotSaved() {
        world = new World(flow(1).stage("book").stage("pay"));
        BreakingCookies sent = new BreakingCookies();
        GuardedRequest request = world.newInstance()
                .check(new IncomingRequest(
                        Map.of("method", "POST", "path", "/book", "body", Map.of()),
                        new RequestCookies(sent, 0),
                        Caller.notAsked()))
                .orElseThrow();
        sent.isBroken = true;

        assertThat(request.complete(200, Map.of())).isEmpty();

        assertThat(world.unsaved).containsExactly("book");
    }

    private void assertRunIsFree() {
        assertThat(send(world.newInstance(), cookies, "pay").orElseThrow().blockedWith())
                .isEmpty();
    }

    private Optional<GuardedRequest> sendWithBody(Supplier<?> body) {
        return world.newInstance()
                .check(new IncomingRequest(
                        new LazyValues(Map.of("method", () -> "POST", "path", () -> "/pay", "body", body)),
                        new RequestCookies(new HashMap<>(cookies), 0),
                        Caller.notAsked()));
    }

    private static RunStore withBrokenLocks(RunStore store, String broken) {
        return replace(
                RunStore.class,
                store,
                (method, answer) -> answer instanceof RunLock lock
                        ? replace(RunLock.class, lock, (called, value) -> {
                            if (called.equals(broken)) {
                                throw new NoSuchMethodError("This is a defect");
                            }
                            return value;
                        })
                        : answer);
    }

    private static <T> T replace(Class<T> type, T original, Change change) {
        return type.cast(Proxy.newProxyInstance(
                type.getClassLoader(), new Class<?>[] {type}, (proxy, method, arguments) -> {
                    if ("equals".equals(method.getName())) {
                        return proxy == arguments[0];
                    }
                    try {
                        return change.apply(method.getName(), method.invoke(original, arguments));
                    } catch (InvocationTargetException exception) {
                        throw exception.getCause();
                    }
                }));
    }

    private static final class BreakingCookies extends HashMap<String, String> {

        private static final long serialVersionUID = 1;

        private boolean isBroken;

        @Override
        public int size() {
            if (isBroken) {
                throw new NoSuchMethodError("This is a defect");
            }
            return super.size();
        }
    }

    @FunctionalInterface
    private interface Change {

        Object apply(String method, Object answer);
    }
}
