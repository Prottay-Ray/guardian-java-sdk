package io.github.prottayray.guardian.core.internal.redis;

import io.github.prottayray.guardian.core.internal.request.FlowGuard;
import io.github.prottayray.guardian.core.internal.request.GuardedRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/**
 * Keeps every cookie and sends requests in any order: old cookies, slow handlers, expired runs, instances that hang or
 * whose clocks are wrong, and answers of Redis that get lost.
 *
 * <p>It knows for each cookie how many stages next to Redis had counted when the cookie was written. When a stage next
 * to Redis counts from an older cookie than the newest one, something of the run counts twice.
 */
final class Attacker {

    private static final int STEPS = 25;

    /** How many stages next to Redis counted. Shows that the search does not only look at refused requests. */
    int counted;

    private final Random random;
    private final RandomFlow flow;
    private final World world;
    private final List<FlowGuard> instances;
    private final List<Cookie> cookies = new ArrayList<>();
    private final List<Pending> pending = new ArrayList<>();
    private final List<String> story = new ArrayList<>();

    Attacker(RandomFlow flow, World world, Random random) {
        this.flow = flow;
        this.world = world;
        this.random = random;
        this.instances = List.of(
                world.newInstance(),
                world.newInstance(Duration.ofSeconds(random.nextInt(120))),
                world.newInstance(Duration.ofSeconds(-random.nextInt(120))));
    }

    /** Returns how it made a stage count twice, or nothing. */
    Optional<String> attack() {
        world.redis.entries.clear();
        cookies.clear();
        pending.clear();
        story.clear();
        for (int step = 0; step < STEPS; step++) {
            boolean countsTwice = cookies.isEmpty() ? send(null, 0) : step();
            if (countsTwice) {
                return Optional.of(flow + "\n" + String.join("\n", story));
            }
        }
        return Optional.empty();
    }

    private boolean step() {
        int choice = random.nextInt(20);
        if (choice < 3 && !pending.isEmpty()) {
            return finish(pending.remove(random.nextInt(pending.size())));
        }
        if (choice < 6) {
            Duration time = Duration.ofSeconds(random.nextInt(5, 70));
            boolean hangs = choice == 3;
            story.add(time.toSeconds() + " s pass" + (hangs ? " while all instances hang" : ""));
            if (hangs) {
                world.hangFor(time);
            } else {
                world.waitFor(time);
            }
            return false;
        }
        Cookie cookie = cookies.get(random.nextInt(cookies.size()));
        List<Integer> next = flow.successors().get(cookie.stage);
        return send(cookie, next.get(random.nextInt(next.size())));
    }

    private boolean send(Cookie cookie, int stage) {
        int instance = random.nextInt(instances.size());
        String what = "cookie " + (cookie == null ? "none" : cookies.indexOf(cookie)) + " -> stage " + stage;
        world.redis.lostAnswers = random.nextInt(15) == 0 ? 1 : 0;
        GuardedRequest request = World.send(
                        instances.get(instance), cookie == null ? Map.of() : cookie.content, RandomFlow.nameOf(stage))
                .orElseThrow();
        world.redis.lostAnswers = 0;
        if (request.blockedWith().isPresent()) {
            return false;
        }
        Run run = cookie == null ? new Run() : cookie.run;
        boolean comesFromRedis = cookie != null && flow.onServerSide().get(cookie.stage);
        // A reference means the run as it is now.
        int counts = cookie == null || comesFromRedis ? run.counts : cookie.counts;
        Pending handler = new Pending(request, run, stage, counts, what);
        if (random.nextInt(3) == 0) {
            story.add("begin " + what + " on instance " + instance);
            pending.add(handler);
            return false;
        }
        return finish(handler);
    }

    private boolean finish(Pending handler) {
        if (random.nextInt(8) == 0) {
            story.add("fail " + handler.what);
            handler.request.complete(500, Map.of());
            return false;
        }
        int before = world.redis.saves;
        world.redis.lostAnswers = random.nextInt(15) == 0 ? random.nextInt(1, 3) : 0;
        Map<String, String> after = World.succeed(handler.request, Map.of());
        world.redis.lostAnswers = 0;
        boolean isSaved = world.redis.saves > before;
        boolean countsTwice = isSaved && handler.counts != handler.run.counts;
        if (isSaved) {
            counted++;
            handler.run.counts++;
        }
        story.add("finish " + handler.what + (isSaved ? ", counts" : "")
                + (after.isEmpty() ? "" : ", cookie " + cookies.size()));
        if (!after.isEmpty()) {
            cookies.add(new Cookie(after, handler.run, handler.stage, isSaved ? handler.run.counts : handler.counts));
        }
        return countsTwice;
    }

    /** What the attacker knows about a run. */
    private static final class Run {
        private int counts;
    }

    private record Cookie(Map<String, String> content, Run run, int stage, int counts) {}

    private record Pending(GuardedRequest request, Run run, int stage, int counts, String what) {}
}
